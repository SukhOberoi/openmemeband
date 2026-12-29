package club.touchtech.openmemeband.features

import android.content.Context
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A build without the Google Home APIs SDK (it isn't on a public Maven repository, see
 * docs/google-home.md). Lights says so instead of connecting; src/homeapis has the real one.
 */
@Suppress("UNUSED_PARAMETER")
class GoogleHomeLights(context: Context, scope: CoroutineScope) : LightsHome {
    override val state: StateFlow<HomeLinkState> = MutableStateFlow(HomeLinkState.Unavailable)

    override fun attach(activity: ComponentActivity) = Unit

    override suspend fun connect(): Boolean = false

    override suspend fun setOn(id: String, on: Boolean): Boolean = false

    override suspend fun setLevel(id: String, percent: Int): Boolean = false

    override suspend fun setKelvin(id: String, kelvin: Int): Boolean = false

    override suspend fun setHue(id: String, hue: Int): Boolean = false
}
