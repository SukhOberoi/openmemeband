package club.touchtech.openmemeband.features

import android.content.Context
import androidx.activity.ComponentActivity
import club.touchtech.openmemeband.diagnostics.LogBook
import com.google.home.ConnectivityState
import com.google.home.DeviceType
import com.google.home.FactoryRegistry
import com.google.home.Home
import com.google.home.HomeClient
import com.google.home.HomeConfig
import com.google.home.HomeDevice
import com.google.home.PermissionsResultStatus
import com.google.home.PermissionsState
import com.google.home.matter.standard.ColorTemperatureLightDevice
import com.google.home.matter.standard.DimmableLightDevice
import com.google.home.matter.standard.ExtendedColorLightDevice
import com.google.home.matter.standard.LevelControl
import com.google.home.matter.standard.LevelControlTrait
import com.google.home.matter.standard.OnOff
import com.google.home.matter.standard.OnOffLightDevice
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The lights in the user's Google Home, through the Google Home APIs for Android. Any light the
 * Google Home app can switch shows up, including cloud-linked ones such as Wipro / Tuya bulbs.
 * Only built when the SDK is in homeapis-sdk/ (docs/google-home.md).
 *
 * Needs the user's consent, given once on Google's permission screen; the app's OAuth client
 * (package name and signing key's SHA-1) must exist in the user's Google Cloud project, with the
 * user as a test user.
 */
class GoogleHomeLights(context: Context, private val scope: CoroutineScope) : LightsHome {
    private val client: HomeClient = Home.getClient(
        context.applicationContext,
        HomeConfig(
            coroutineContext = Dispatchers.IO,
            factoryRegistry = FactoryRegistry(
                traits = listOf(OnOff, LevelControl),
                types = LIGHT_TYPES,
            ),
            homePlatformScope = HomeConfig.HomePlatformScope.HOME_PLATFORM_SCOPE_VERSION_1,
        ),
    )

    private val _state = MutableStateFlow<HomeLinkState>(HomeLinkState.Checking)
    override val state: StateFlow<HomeLinkState> = _state.asStateFlow()

    /** Each light's latest device type, whose traits take the commands. */
    private val latest = ConcurrentHashMap<String, DeviceType>()

    init {
        scope.launch {
            runCatching {
                client.hasPermissions().collectLatest { permission ->
                    when (permission) {
                        PermissionsState.GRANTED -> watchLights()
                        PermissionsState.PERMISSIONS_STATE_UNINITIALIZED -> _state.value = HomeLinkState.Checking
                        else -> {
                            latest.clear()
                            _state.value = HomeLinkState.NeedsPermission
                        }
                    }
                }
            }.onFailure {
                LogBook.w("Lights: Google Home permission check failed", it)
                _state.value = HomeLinkState.Failed(it.message ?: it.javaClass.simpleName)
            }
        }
    }

    override fun attach(activity: ComponentActivity) {
        runCatching { client.registerActivityResultCallerForPermissions(activity) }
            .onFailure { LogBook.w("Lights: couldn't hook Google Home's permission screen", it) }
    }

    override suspend fun connect(): Boolean {
        val result = runCatching { client.requestPermissions() }
            .onFailure { LogBook.w("Lights: Google Home permission request failed", it) }
            .getOrNull() ?: return false
        if (result.status != PermissionsResultStatus.SUCCESS) LogBook.i("Lights: Google Home permission ${result.status}")
        return result.status == PermissionsResultStatus.SUCCESS
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun watchLights() {
        client.devices()
            .flatMapLatest { devices ->
                val each = devices.map { device -> device.types().map { types -> toLight(device, types) } }
                if (each.isEmpty()) flowOf(emptyList()) else combine(each) { it.toList() }
            }
            .catch {
                LogBook.w("Lights: reading Google Home devices failed", it)
                _state.value = HomeLinkState.Failed(it.message ?: it.javaClass.simpleName)
            }
            .collect { found ->
                val lights = found.filterNotNull().sortedBy { it.name.lowercase() }
                latest.keys.retainAll(lights.map { it.id }.toSet())
                _state.value = HomeLinkState.Ready(lights)
            }
    }

    /** The device as a light, or null when it isn't one. */
    private fun toLight(device: HomeDevice, types: Set<DeviceType>): HomeLight? {
        val type = types.firstOrNull { t -> LIGHT_TYPES.any { it == t.factory } } ?: return null
        val id = device.id.id
        latest[id] = type
        val traits = type.traits()
        val onOff = traits.filterIsInstance<OnOff>().firstOrNull()
        val level = traits.filterIsInstance<LevelControl>().firstOrNull()?.currentLevel
        val connectivity = type.metadata.sourceConnectivity.connectivityState
        return HomeLight(
            id = id,
            name = device.name.ifBlank { "Light" },
            on = onOff?.onOff,
            level = level?.toInt()?.let(SmartLights::percentOf),
            online = connectivity == ConnectivityState.ONLINE || connectivity == ConnectivityState.PARTIALLY_ONLINE,
        )
    }

    override suspend fun setOn(id: String, on: Boolean): Boolean {
        val onOff = latest[id]?.traits()?.filterIsInstance<OnOff>()?.firstOrNull() ?: return false
        if (on) onOff.on() else onOff.off()
        return true
    }

    override suspend fun setLevel(id: String, percent: Int): Boolean {
        val level = latest[id]?.traits()?.filterIsInstance<LevelControl>()?.firstOrNull() ?: return false
        level.moveToLevelWithOnOff(
            level = SmartLights.levelOf(percent).toUByte(),
            transitionTime = null,
            optionsMask = LevelControlTrait.OptionsBitmap(),
            optionsOverride = LevelControlTrait.OptionsBitmap(),
        )
        return true
    }

    private companion object {
        val LIGHT_TYPES = listOf(OnOffLightDevice, DimmableLightDevice, ColorTemperatureLightDevice, ExtendedColorLightDevice)
    }
}
