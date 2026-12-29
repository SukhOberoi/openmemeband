package club.touchtech.openmemeband.ui.band

import android.app.Application
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.HomeLight
import club.touchtech.openmemeband.features.HomeLinkState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class LightsViewModel(application: Application) : BandScreenViewModel(application) {
    private val lights = hub.lights
    val home: StateFlow<HomeLinkState> = lights.home.state

    fun connect() {
        viewModelScope.launch { if (!lights.home.connect()) say(R.string.lights_connect_failed) }
    }

    fun setOn(light: HomeLight, on: Boolean) {
        viewModelScope.launch {
            val ok = runCatching { lights.home.setOn(light.id, on) }.getOrDefault(false)
            if (!ok) say(R.string.lights_change_failed)
        }
    }

    fun openOnBand() = say(if (lights.openOnBand()) R.string.lights_opening else R.string.band_not_connected)
}
