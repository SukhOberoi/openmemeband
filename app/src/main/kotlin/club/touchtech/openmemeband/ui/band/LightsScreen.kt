package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.HomeLight
import club.touchtech.openmemeband.features.HomeLinkState
import club.touchtech.openmemeband.features.SmartLights
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * Lights for the Lights band app: connect Google Home once, see and switch the lights here, and
 * put the band app on the band. The band asks the phone, which asks Google Home.
 */
@Composable
fun LightsScreen(vm: LightsViewModel = viewModel(), files: FacesAppsViewModel = viewModel()) {
    val navigator = nav
    val home by vm.home.collectAsStateWithLifecycle()
    val apps by files.apps.collectAsStateWithLifecycle()
    val shipped by files.bundledLights.collectAsStateWithLifecycle()
    val appsUnavailable by files.bandAppsUnavailable.collectAsStateWithLifecycle()
    val bundled = shipped.takeUnless { appsUnavailable }
    val job by files.job.collectAsStateWithLifecycle()
    val jobFrom by files.jobFrom.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val working = job is FileJob.Working
    val app = apps?.firstOrNull { it.packageName == SmartLights.APP }
    CollectBandMessages(vm.messages)
    CollectBandMessages(files.messages)

    // The band's app list is read on demand; read it here so Install / Update show.
    LaunchedEffect(connected) { if (connected && apps == null) files.refresh() }

    PushedScreen(
        title = stringResource(R.string.lights_title),
        onBack = { navigator.back() },
        subtitle = stringResource(R.string.lights_subtitle),
        state = rememberLazyListState(),
    ) {
        if (job != FileJob.Idle && jobFrom == Route.Lights) item(key = "job") { JobCard(job, fileName, files::clearResult) }
        if (apps != null && app == null) item(key = "install") { InstallCard(bundled, appsUnavailable, busy = working) { files.installBundled(bundled, Route.Lights) } }

        when (val s = home) {
            HomeLinkState.Unavailable -> item(key = "home") {
                StatusBanner(Tone.WARN, Indicator.DASHED, stringResource(R.string.lights_unavailable_title), stringResource(R.string.lights_unavailable_body), null, {})
            }
            HomeLinkState.Checking -> item(key = "home") { CheckingRow() }
            HomeLinkState.NeedsPermission -> item(key = "home") { ConnectCard(vm::connect) }
            is HomeLinkState.Failed -> item(key = "home") {
                StatusBanner(Tone.ERROR, Indicator.DOT, stringResource(R.string.lights_failed_title), s.reason, stringResource(R.string.lights_retry), vm::connect)
            }
            is HomeLinkState.Ready -> {
                if (s.lights.isEmpty()) {
                    item(key = "home") { EmptyCard() }
                } else {
                    item(key = "head") { SectionTitle(stringResource(R.string.lights_in_home)) }
                    item(key = "lights") {
                        RowGroup {
                            s.lights.forEach { light -> row { LightRow(light) { vm.setOn(light, it) } } }
                        }
                    }
                    if (s.lights.size > SmartLights.MAX_LIGHTS) item(key = "more") { Footnote(stringResource(R.string.lights_band_limit, SmartLights.MAX_LIGHTS)) }
                }
            }
        }

        if (app != null) {
            item(key = "band") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PillButton(
                        stringResource(R.string.lights_open_on_band),
                        vm::openOnBand,
                        Modifier.fillMaxWidth(),
                        style = PillStyle.OUTLINED,
                        large = true,
                        enabled = connected,
                        icon = R.drawable.ic_watch,
                        content = Omb.colors.primary,
                    )
                    if (bundled != null && navUpdateAvailable(app, bundled)) {
                        PillButton(
                            stringResource(R.string.lights_update, bundled.manifest.versionName),
                            { files.installBundled(bundled, Route.Lights) },
                            Modifier.fillMaxWidth(),
                            enabled = !working,
                            icon = R.drawable.ic_sync,
                        )
                    }
                }
            }
        }
        item(key = "note") { Footnote(stringResource(R.string.lights_how_note)) }
    }
}

@Composable
private fun LightRow(light: HomeLight, onChange: (Boolean) -> Unit) {
    val c = Omb.colors
    val on = light.on == true && light.online
    ListRow(
        title = light.name,
        subtitle = when {
            !light.online -> stringResource(R.string.lights_offline)
            on && light.level != null -> stringResource(R.string.lights_on_level, light.level)
            on -> stringResource(R.string.lights_on)
            else -> stringResource(R.string.lights_off)
        },
        enabled = light.online,
        onClick = { onChange(!on) },
        leading = {
            IconTile(
                R.drawable.ic_lightbulb,
                container = if (on) c.sunContainer else c.surfaceContainer,
                content = if (on) c.onSunContainer else c.textSecondary,
            )
        },
        trailing = { OmbSwitch(on, onChange, enabled = light.online) },
    )
}

@Composable
private fun ConnectCard(onConnect: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.sunContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.lights_connect_title), style = Omb.text.cardTitle, color = c.onSunContainer)
        Text(stringResource(R.string.lights_connect_body), style = Omb.text.rowSub, color = c.onSunContainer)
        PillButton(stringResource(R.string.lights_connect), onConnect, icon = R.drawable.ic_lightbulb, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun InstallCard(bundled: BundledApp?, unavailable: Boolean, busy: Boolean, onInstall: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.mintContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.lights_install_title), style = Omb.text.cardTitle, color = c.onMintContainer)
        Text(
            stringResource(
                when {
                    unavailable -> R.string.band_apps_unavailable_body
                    bundled != null -> R.string.lights_install_body
                    else -> R.string.lights_install_missing
                },
            ),
            style = Omb.text.rowSub,
            color = c.onMintContainer,
        )
        if (bundled != null) {
            PillButton(stringResource(R.string.band_install), onInstall, enabled = !busy, icon = R.drawable.ic_upload_file, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun EmptyCard() {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconTile(R.drawable.ic_lightbulb, size = 56.dp)
        Text(stringResource(R.string.lights_empty_title), style = Omb.text.cardTitle, color = c.text)
        Text(stringResource(R.string.lights_empty_body), style = Omb.text.rowSub, color = c.textSecondary, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CheckingRow() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), color = Omb.colors.primary, strokeWidth = 2.dp)
        Text(stringResource(R.string.lights_checking), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}
