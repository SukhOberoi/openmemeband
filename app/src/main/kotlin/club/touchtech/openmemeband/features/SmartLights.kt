package club.touchtech.openmemeband.features

import androidx.activity.ComponentActivity
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * A light in the user's home: [level] in percent (1–100), null when it can't dim; [on] null when it
 * doesn't say. [whites] is the range of white it can make, in kelvin, when it can change its white
 * (warm to cool); [colours] says it can take any hue. [kelvin] and [hue] (degrees, 0–359) are its
 * current white and colour when it reports them, and [mode] which of the two it's showing.
 */
data class HomeLight(
    val id: String,
    val name: String,
    val on: Boolean?,
    val level: Int?,
    val online: Boolean,
    val whites: IntRange? = null,
    val colours: Boolean = false,
    val kelvin: Int? = null,
    val hue: Int? = null,
    val mode: ColourMode? = null,
)

/** Whether a light is showing a white (colour temperature) or a colour (hue). */
enum class ColourMode { WHITE, COLOUR }

/** Where the phone stands with the user's smart home. */
sealed interface HomeLinkState {
    /** This build has no Google Home support (see [GoogleHomeLights]). */
    data object Unavailable : HomeLinkState

    /** Still finding out whether the app may see the home. */
    data object Checking : HomeLinkState

    /** The user hasn't let the app see their home yet. */
    data object NeedsPermission : HomeLinkState

    data class Ready(val lights: List<HomeLight>) : HomeLinkState

    data class Failed(val reason: String) : HomeLinkState
}

/** The smart home the lights live in. One instance per process. */
interface LightsHome {
    val state: StateFlow<HomeLinkState>

    /** Hooks the permission screen to [activity]; call from its onCreate, before it starts. */
    fun attach(activity: ComponentActivity)

    /** Shows the provider's permission screen. True when the user allowed access. */
    suspend fun connect(): Boolean

    suspend fun setOn(id: String, on: Boolean): Boolean

    suspend fun setLevel(id: String, percent: Int): Boolean

    /** A white between warm and cool, in kelvin, within the light's [HomeLight.whites]. */
    suspend fun setKelvin(id: String, kelvin: Int): Boolean

    /** A fully saturated colour, [hue] in degrees (0–359). */
    suspend fun setHue(id: String, hue: Int): Boolean
}

/**
 * The phone side of the Lights band app (bandapp/lights). The band can't reach the network, so
 * it asks us and we ask Google Home: the app says hello, we send the lights, it sends `set` and
 * we answer with the light's new state or `fail` (bandapp/README.md, "Lights' messages").
 *
 * Light names go to the band, never to the logs: logs say how many.
 */
class SmartLights(val home: LightsHome, private val link: BandAppLink, private val scope: CoroutineScope) : BandAppLink.Handler {
    @Volatile private var lastHello = 0L

    @Volatile private var lastList = 0L

    private var lists = 0
    private var changes = 0
    private var failures = 0

    init {
        link.register(APP, this)
        scope.launch {
            // The home changed (a light switched elsewhere, or permission came): an open band app hears it now.
            home.state.collect { if (live()) sendList() }
        }
    }

    fun installed(): BandApp? = link.installed(APP)

    /** Opens the band app. False when it isn't on the band or the band isn't connected. */
    fun openOnBand(): Boolean = installed() != null && link.open(APP)

    override fun onConnected() = Unit

    override fun onMessage(payload: ByteArray) {
        val msg = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        when (msg.optString("t")) {
            "hello" -> {
                lastHello = System.currentTimeMillis()
                // The app repeats hello until it's welcomed; one list is enough.
                if (lastHello - lastList > HELLO_DEBOUNCE_MS) sendList()
            }
            "get" -> {
                lastHello = System.currentTimeMillis()
                sendList()
            }
            "set" -> {
                lastHello = System.currentTimeMillis()
                val id = msg.optString("i").ifEmpty { return }
                when {
                    msg.has("b") -> msg.optInt("b").coerceIn(1, 100).let { b ->
                        scope.launch { apply(id, { home.setLevel(id, b) }) { it.copy(on = true, level = b) } }
                    }
                    msg.has("k") -> msg.optInt("k").let { k ->
                        scope.launch { apply(id, { home.setKelvin(id, k) }) { it.copy(kelvin = k, mode = ColourMode.WHITE) } }
                    }
                    msg.has("h") -> msg.optInt("h").mod(360).let { h ->
                        scope.launch { apply(id, { home.setHue(id, h) }) { it.copy(hue = h, mode = ColourMode.COLOUR) } }
                    }
                    msg.has("on") -> msg.optBoolean("on").let { on ->
                        scope.launch { apply(id, { home.setOn(id, on) }) { it.copy(on = on) } }
                    }
                }
            }
        }
    }

    /** Runs [change]; then sends the light as [after] makes it, or `fail`. */
    private suspend fun apply(id: String, change: suspend () -> Boolean, after: (HomeLight) -> HomeLight) {
        changes++
        val ok = runCatching { change() }.onFailure { LogBook.w("Lights: changing a light failed", it) }.getOrDefault(false)
        if (!ok) {
            failures++
            link.send(APP, JSONObject().put("t", "fail").put("i", id).toString())
            return
        }
        // What the light is now, as far as we know: Google Home reports the change itself a
        // moment later, and that goes out as a new list.
        val light = (home.state.value as? HomeLinkState.Ready)?.lights?.firstOrNull { it.id == id } ?: return
        link.send(APP, lightJson(after(light)).put("t", "light").toString())
    }

    private fun sendList() {
        val msg = JSONObject().put("t", "lights")
        when (val s = home.state.value) {
            HomeLinkState.Checking -> return // its answer comes as a state change
            HomeLinkState.Unavailable, HomeLinkState.NeedsPermission -> msg.put("s", "setup")
            is HomeLinkState.Failed -> msg.put("s", "error")
            is HomeLinkState.Ready -> {
                val shown = s.lights.take(MAX_LIGHTS)
                msg.put("s", if (shown.isEmpty()) "none" else "ok")
                msg.put("l", JSONArray().apply { shown.forEach { put(lightJson(it)) } })
            }
        }
        if (link.send(APP, msg.toString())) {
            lastList = System.currentTimeMillis()
            lists++
        }
    }

    private fun lightJson(l: HomeLight): JSONObject = JSONObject()
        .put("i", l.id)
        .put("n", l.name.take(NAME_MAX))
        .put("on", l.on == true)
        .put("b", l.level ?: -1)
        .put("o", l.online)
        .apply {
            l.whites?.let { put("ct", JSONArray().put(it.first).put(it.last)) }
            if (l.colours) put("hs", true)
            l.kelvin?.let { put("k", it) }
            l.hue?.let { put("h", it) }
            when (l.mode) {
                ColourMode.WHITE -> put("m", "ct")
                ColourMode.COLOUR -> put("m", "hs")
                null -> Unit
            }
        }

    private fun live() = System.currentTimeMillis() - lastHello < LIVE_MS

    fun report(): List<String> {
        val s = home.state.value
        val home = when (s) {
            is HomeLinkState.Ready -> "connected, ${s.lights.size} lights"
            else -> s.javaClass.simpleName
        }
        return listOf("Lights: Google Home $home, band app ${if (installed() != null) "installed" else "not installed"}; $lists lists sent, $changes changes, $failures failed")
    }

    companion object {
        const val APP = "${BandAppLink.OUR_PREFIX}.lights"

        /** The band app shows at most this many (bandapp/lights MAX_LIGHTS). */
        const val MAX_LIGHTS = 12
        private const val NAME_MAX = 40
        private const val HELLO_DEBOUNCE_MS = 1_500L
        private const val LIVE_MS = 10 * 60_000L

        /** Google Home's light levels run 0–254 (Matter Level Control). */
        fun percentOf(level: Int): Int = ((level * 100 + 127) / 254).coerceIn(1, 100)

        fun levelOf(percent: Int): Int = ((percent.coerceIn(1, 100) * 254 + 50) / 100).coerceIn(1, 254)

        /** Colour temperature: Google Home speaks mireds (a million over kelvin), the band kelvin. */
        fun kelvinOf(mireds: Int): Int = (1_000_000 + mireds / 2) / mireds.coerceAtLeast(1)

        fun miredsOf(kelvin: Int): Int = (1_000_000 + kelvin / 2) / kelvin.coerceAtLeast(1)

        /** Google Home's hues run 0–254 for a full turn; the band's are degrees, 0–359. */
        fun degreesOf(hue: Int): Int = ((hue.coerceIn(0, 254) * 360 + 127) / 254) % 360

        fun hueOf(degrees: Int): Int = (degrees.mod(360) * 254 + 180) / 360
    }
}
