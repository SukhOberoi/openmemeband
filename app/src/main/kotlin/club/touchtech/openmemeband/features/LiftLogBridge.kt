package club.touchtech.openmemeband.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.HelloDebounce
import club.touchtech.openmemeband.protocol.features.LiftLogAutoOpen
import club.touchtech.openmemeband.protocol.features.LiftLogBand
import club.touchtech.openmemeband.protocol.features.LiftLogBandDiff
import club.touchtech.openmemeband.protocol.features.LiftLogMessage
import club.touchtech.openmemeband.protocol.features.LiftLogState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * LiftLog's current workout on the band (contract: liftlog-band-contract.md). LiftLog broadcasts
 * its state to holders of its CONTROL_WORKOUT permission; we split it into a header and one
 * message per exercise for the LiftLog band app (bandapp/liftlog), sending only what changed since
 * the app's last hello. The band app's set taps go back to LiftLog unchanged as commands.
 *
 * LiftLog owns the workout; nothing here changes it. Workout contents (names, reps, weights) are
 * never logged: logs say how many.
 */
class LiftLogBridge(
    private val context: Context,
    private val link: BandAppLink,
    private val settings: () -> FeatureState,
    private val update: ((FeatureState) -> FeatureState) -> Unit,
) : BandAppLink.Handler {

    /** What the phone screen shows. */
    data class Status(val active: Boolean = false)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private val lock = Any()
    private val diff = LiftLogBandDiff()

    /** LiftLog's last state; null until it sends one. */
    private var state: LiftLogState? = null

    /** The band app said hello since the band connected: what it shows follows the state. */
    private var live = false
    private val hellos = HelloDebounce()

    /** When we last asked LiftLog to `sync`: the state that answers it is no workout starting. */
    private var lastSyncAt: Long? = null

    /** The workout last opened on the band by itself; saved too, so a restart doesn't open it again. */
    private var openedId: String? = null

    private var states = 0
    private var badStates = 0
    private var sent = 0
    private var commands = 0
    private var syncs = 0
    private var needs = 0
    private var opens = 0
    private var ends = 0

    /** One receiver per LiftLog package, each only accepting broadcasts from that package's signature. */
    private fun receiverFor(pkg: String) = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_STATE || liftLogPackage(context) != pkg) return
            runCatching { onState(intent.getStringExtra(EXTRA_JSON)) }.onFailure { LogBook.w("LiftLog state failed", it) }
        }
    }

    init {
        link.register(APP, this)
    }

    /** Listens for LiftLog's state for as long as the app runs (its service keeps it running). */
    fun start() {
        // Only LiftLog (signed with its key, which holds this permission) can send us its state.
        for (pkg in PACKAGES) {
            ContextCompat.registerReceiver(context, receiverFor(pkg), IntentFilter(ACTION_STATE), "$pkg.permission.SEND_WORKOUT_STATE", null, ContextCompat.RECEIVER_EXPORTED)
        }
    }

    fun onDisconnected() {
        synchronized(lock) {
            live = false
            diff.reset()
            hellos.reset()
        }
    }

    /** The permission was just granted on the phone: ask LiftLog for its state, and show the change. */
    fun onPermissionChanged() {
        if (hasPermission(context)) sendCommand(SYNC)
        synchronized(lock) { if (live) sendLocked(current()) }
    }

    override fun onConnected() = Unit

    override fun onMessage(payload: ByteArray) {
        val text = payload.decodeToString()
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (val t = msg.optString("t")) {
            "hello" -> onHello(msg.optString("l").ifEmpty { null })
            "need" -> {
                val list = msg.optJSONArray("i") ?: return
                val wanted = (0 until list.length()).map { list.optInt(it, -1) }.filter { it >= 0 }.toSet()
                synchronized(lock) {
                    needs += wanted.size
                    val s = state as? LiftLogState.Active ?: return
                    if (!ready()) return
                    wanted.filter { it < s.exercises.size }.forEach { sendOne(LiftLogBand.exercise(s, it)) }
                }
            }
            in LiftLogBand.COMMANDS -> {
                commands++
                // Without LiftLog or its permission the command goes nowhere: say why on the band.
                if (!ready()) {
                    synchronized(lock) { sendLocked(current()) }
                    return
                }
                LogBook.i("LiftLog: passing a $t command from the band")
                sendCommand(text)
            }
        }
    }

    private fun onHello(launch: String?) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            // The app repeats hello until it's welcomed; one full send per launch is enough.
            if (!hellos.isNewLaunch(launch, now)) return
            live = true
            diff.reset()
            sendLocked(current())
        }
        LogBook.i("LiftLog band app connected")
        if (hasPermission(context)) sendCommand(SYNC)
    }

    private fun onState(json: String?) {
        val next = json?.let(LiftLogState::parse)
        if (next == null) {
            badStates++
            LogBook.w("LiftLog sent a state this version can't read (${json?.length ?: 0} chars)")
            return
        }
        val open: Boolean
        synchronized(lock) {
            states++
            val before = state
            state = next
            val started = next is LiftLogState.Active && (before as? LiftLogState.Active)?.id != next.id
            val ended = before is LiftLogState.Active && next is LiftLogState.Idle
            val lastOpened = openedId ?: settings().liftLogOpenedId
            open = LiftLogAutoOpen.shouldOpen(before, next, lastOpened, lastSyncAt, System.currentTimeMillis()) &&
                settings().liftLogAutoOpen && link.installed(APP) != null
            if (started) LogBook.i("LiftLog workout ${if (before == null) "open" else "started"}, ${next.exercises.size} exercises" + if (open) ": opening the band app" else "")
            if (ended) {
                LogBook.i("LiftLog workout finished")
                ends++
                // The band app shows a finished screen in place of the idle one.
                if (live && link.send(APP, LiftLogBand.END)) diff.sent(LiftLogBand.none(LiftLogBand.WHY_IDLE))
            } else if (live) {
                sendLocked(current())
            }
        }
        _status.value = Status(active = next is LiftLogState.Active)
        if (open) {
            val id = (next as LiftLogState.Active).id
            // The app then says hello and gets the whole workout. Only a workout actually opened is remembered.
            if (link.open(APP)) {
                opens++
                synchronized(lock) { openedId = id }
                update { it.copy(liftLogOpenedId = id) }
            }
        }
    }

    /** What the band app should show now. Caller holds [lock]. */
    private fun current(): List<LiftLogMessage> = when {
        !installed(context) -> listOf(LiftLogBand.none(LiftLogBand.WHY_NO_APP))
        !hasPermission(context) -> listOf(LiftLogBand.none(LiftLogBand.WHY_PERMISSION))
        else -> when (val s = state) {
            is LiftLogState.Active -> LiftLogBand.messages(s)
            else -> listOf(LiftLogBand.none(LiftLogBand.WHY_IDLE))
        }
    }

    /** Sends those of [messages] the band app doesn't have. Caller holds [lock]. */
    private fun sendLocked(messages: List<LiftLogMessage>) {
        diff.changed(messages).forEach { if (!sendOne(it)) return }
    }

    private fun sendOne(message: LiftLogMessage): Boolean {
        if (!link.send(APP, message.json)) return false
        diff.sent(message)
        sent++
        return true
    }

    private fun ready() = installed(context) && hasPermission(context)

    /** To LiftLog only, which only takes commands from holders of its permission. */
    private fun sendCommand(json: String) {
        if (json == SYNC) {
            syncs++
            synchronized(lock) { lastSyncAt = System.currentTimeMillis() }
        }
        val pkg = liftLogPackage(context) ?: return
        runCatching { context.sendBroadcast(Intent(ACTION_COMMAND).setPackage(pkg).putExtra(EXTRA_JSON, json)) }
            .onFailure { LogBook.w("LiftLog command failed", it) }
    }

    fun report(): List<String> = listOf(
        "LiftLog: ${if (installed(context)) "installed" else "not installed"}, permission ${if (hasPermission(context)) "granted" else "not granted"}, " +
            "band app ${if (link.installed(APP) != null) "installed" else "not installed"}, workout ${if (_status.value.active) "open" else "not open"}; " +
            "$states states ($badStates unreadable), $sent sent, $needs asked for, $commands commands, $syncs syncs, $opens opens, $ends ends",
    )

    companion object {
        const val APP = "${BandAppLink.OUR_PREFIX}.liftlog"

        /**
         * LiftLog's packages, preferred first: a separately installed build ("LiftLog Band"), then the store app.
         * LiftLog names its permissions after its package (`<package>.permission.CONTROL_WORKOUT` and the signature
         * permission `<package>.permission.SEND_WORKOUT_STATE`); both must be in the manifest's uses-permission.
         */
        private val PACKAGES = listOf("com.limajuice.liftlog.band", "com.limajuice.liftlog")
        private const val ACTION_STATE = "com.limajuice.liftlog.action.WORKOUT_STATE"
        private const val ACTION_COMMAND = "com.limajuice.liftlog.action.WORKOUT_COMMAND"
        private const val EXTRA_JSON = "json"
        private const val SYNC = """{"t":"sync"}"""

        /** The installed LiftLog that can be controlled, which is one that declares the permission, or null. */
        fun liftLogPackage(context: Context): String? =
            PACKAGES.firstOrNull { runCatching { context.packageManager.getPermissionInfo(permissionOf(it), 0) }.isSuccess }

        private fun permissionOf(pkg: String) = "$pkg.permission.CONTROL_WORKOUT"

        /** The permission to ask for, or null when no LiftLog that can be controlled is installed. */
        fun permission(context: Context): String? = liftLogPackage(context)?.let(::permissionOf)

        fun installed(context: Context): Boolean = liftLogPackage(context) != null

        fun hasPermission(context: Context): Boolean =
            permission(context)?.let { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } == true
    }
}
