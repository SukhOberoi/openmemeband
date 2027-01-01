package club.touchtech.openmemeband.ui.bandsettings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.LiftLogBridge
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.ui.LocalUnits
import club.touchtech.openmemeband.ui.alerts.openAppInfo
import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.FacesAppsViewModel
import club.touchtech.openmemeband.ui.band.JobCard
import club.touchtech.openmemeband.ui.band.navUpdateAvailable
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.findActivity
import club.touchtech.openmemeband.ui.theme.Omb

private enum class LiftLogCard { READY, ACTIVE, MISSING, NO_APP, NO_ACCESS }

/**
 * The LiftLog band app's page, opened from Faces & apps: whether LiftLog's current workout reaches
 * the band, LiftLog itself and its permission on the phone, opening by itself, and the band app
 * (version, Update, Remove). When the band doesn't have it, the card offers the copy in this APK.
 */
@Composable
fun LiftLogScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val files: FacesAppsViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val status by viewModel.liftLog.collectAsStateWithLifecycle()
    val apps by viewModel.bandApps.collectAsStateWithLifecycle()
    val bundled by files.bundledLiftLog.collectAsStateWithLifecycle()
    val appsUnavailable by files.bandAppsUnavailable.collectAsStateWithLifecycle()
    val job by files.job.collectAsStateWithLifecycle()
    val jobFrom by files.jobFrom.collectAsStateWithLifecycle()
    val fileName by files.fileName.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val navigator = nav
    val resume = rememberResumeTick()
    var answers by remember { mutableIntStateOf(0) }
    // LiftLog's permission only exists while LiftLog is installed: both are checked again on every return.
    val liftLogInstalled = remember(resume) { LiftLogBridge.installed(context) }
    val granted = remember(resume, answers) { LiftLogBridge.hasPermission(context) }
    // Asked here and refused for good: Android won't show its prompt again, so the button goes to App info.
    var asked by rememberSaveable { mutableStateOf(false) }
    val activity = context.findActivity()
    val blocked = asked && !granted && LiftLogBridge.permission(context)?.let { activity?.shouldShowRequestPermissionRationale(it) } == false
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked = true
        answers++
    }
    val allow: () -> Unit = {
        val permission = LiftLogBridge.permission(context)
        if (blocked) context.openAppInfo() else if (permission != null) ask.launch(permission)
    }
    // Granted here or in App info: ask LiftLog for its workout and show it on the band.
    LaunchedEffect(granted) { if (granted) viewModel.liftLogPermissionChanged() }
    var confirmRemove by remember { mutableStateOf(false) }
    CollectBandMessages(files.messages)
    val app = apps?.firstOrNull { it.packageName == LiftLogBridge.APP }
    val installed = app != null
    val working = job is FileJob.Working
    val state = when {
        !installed -> LiftLogCard.MISSING
        !liftLogInstalled -> LiftLogCard.NO_APP
        !granted -> LiftLogCard.NO_ACCESS
        status.active -> LiftLogCard.ACTIVE
        else -> LiftLogCard.READY
    }
    // Nothing to install or update on a band that can't take band apps.
    val shipped = bundled.takeUnless { appsUnavailable }
    val version = app?.versionCode
    val subtitle = when {
        !installed -> stringResource(R.string.bandsettings_nav_app_sub_missing)
        version != null && shipped != null && shipped.manifest.versionCode == version -> stringResource(R.string.bandsettings_nav_app_sub, shipped.manifest.versionName)
        version != null -> stringResource(R.string.bandsettings_nav_app_sub_build, version)
        else -> null
    }

    PushedScreen(stringResource(R.string.bandsettings_liftlog_title), onBack = { navigator.back() }, subtitle = subtitle) {
        if (job != FileJob.Idle && jobFrom == Route.LiftLog) item(key = "job") { JobCard(job, fileName, files::clearResult) }
        item {
            PreviewCard(
                state = state,
                autoOpen = s.liftLogAutoOpen,
                blocked = blocked,
                canInstall = shipped != null,
                appsUnavailable = appsUnavailable,
                busy = working,
                onFix = {
                    when (state) {
                        LiftLogCard.MISSING -> files.installBundled(shipped, Route.LiftLog)
                        LiftLogCard.NO_ACCESS -> allow()
                        else -> Unit
                    }
                },
            )
        }
        item { SectionTitle(stringResource(R.string.bandsettings_liftlog_phone)) }
        item {
            RowGroup {
                row {
                    ListRow(
                        title = stringResource(R.string.bandsettings_liftlog_app),
                        subtitle = stringResource(if (liftLogInstalled) R.string.bandsettings_liftlog_app_installed else R.string.bandsettings_liftlog_app_missing),
                        leading = { IconTile(R.drawable.ic_fitness_center) },
                    )
                }
                row {
                    ListRow(
                        title = stringResource(R.string.bandsettings_liftlog_access),
                        subtitle = stringResource(
                            when {
                                granted -> R.string.bandsettings_liftlog_access_on
                                !liftLogInstalled -> R.string.bandsettings_liftlog_access_no_app
                                blocked -> R.string.settings_perms_blocked
                                else -> R.string.bandsettings_liftlog_access_off
                            },
                        ),
                        leading = { IconTile(R.drawable.ic_key) },
                        trailing = if (!granted && liftLogInstalled) {
                            { PillButton(stringResource(if (blocked) R.string.settings_perms_app_info else R.string.alerts_allow), allow) }
                        } else {
                            null
                        },
                    )
                }
                row {
                    SwitchListRow(
                        stringResource(R.string.bandsettings_liftlog_auto),
                        stringResource(R.string.bandsettings_liftlog_auto_sub),
                        checked = s.liftLogAutoOpen,
                    ) { on -> viewModel.update { it.copy(liftLogAutoOpen = on) } }
                }
            }
        }
        if (app != null) {
            item { SectionTitle(stringResource(R.string.bandsettings_nav_app)) }
            item {
                AppGroup(
                    app = app,
                    bundled = shipped,
                    enabled = !working,
                    canOpen = link is LinkState.Connected,
                    onOpen = { files.openOnBand(app) },
                    onUpdate = { files.installBundled(shipped, Route.LiftLog) },
                    onRemove = { confirmRemove = true },
                )
            }
        }
        item {
            Box(Modifier.padding(horizontal = 4.dp)) { Note(R.drawable.ic_shield, stringResource(R.string.bandsettings_liftlog_note)) }
        }
    }

    if (confirmRemove && app != null) {
        ConfirmDialog(
            question = stringResource(R.string.bandsettings_liftlog_remove_q),
            confirm = stringResource(R.string.fa_remove),
            onConfirm = {
                confirmRemove = false
                files.uninstallApp(app, Route.LiftLog)
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

/** Open on band, version, Update (when this APK has a newer one) and Remove. */
@Composable
private fun AppGroup(app: BandApp, bundled: BundledApp?, enabled: Boolean, canOpen: Boolean, onOpen: () -> Unit, onUpdate: () -> Unit, onRemove: () -> Unit) {
    val c = Omb.colors
    val code = app.versionCode
    val update = navUpdateAvailable(app, bundled)
    RowGroup {
        row {
            ListRow(
                title = stringResource(R.string.bandsettings_liftlog_open),
                subtitle = stringResource(R.string.bandsettings_liftlog_open_sub),
                enabled = canOpen,
                onClick = onOpen,
                leading = { IconTile(R.drawable.ic_watch) },
                trailing = { PillButton(stringResource(R.string.bandsettings_liftlog_open_button), onOpen, enabled = canOpen) },
            )
        }
        row {
            val value = when {
                code == null -> null
                bundled != null && bundled.manifest.versionCode == code -> stringResource(R.string.bandsettings_nav_version_value, bundled.manifest.versionName, code)
                else -> stringResource(R.string.bandsettings_nav_build, code)
            }
            ListRow(
                title = stringResource(R.string.bandsettings_nav_version),
                subtitle = value,
                leading = { IconTile(R.drawable.ic_fitness_center) },
            )
        }
        if (update && bundled != null) {
            row {
                ListRow(
                    title = stringResource(R.string.bandsettings_nav_update, bundled.manifest.versionName),
                    subtitle = stringResource(R.string.bandsettings_liftlog_update_sub),
                    enabled = enabled,
                    onClick = onUpdate,
                    leading = { IconTile(R.drawable.ic_sync) },
                    trailing = { PillButton(stringResource(R.string.band_update), onUpdate, enabled = enabled) },
                )
            }
        }
        if (app.canRemove) {
            row {
                ListRow(
                    title = stringResource(R.string.bandsettings_nav_remove),
                    subtitle = stringResource(R.string.bandsettings_nav_remove_sub),
                    enabled = enabled,
                    onClick = onRemove,
                    leading = { IconTile(R.drawable.ic_delete_outline, container = c.roseContainer, content = c.onRoseContainer) },
                )
            }
        }
    }
}

@Composable
private fun PreviewCard(state: LiftLogCard, autoOpen: Boolean, blocked: Boolean, canInstall: Boolean, appsUnavailable: Boolean, busy: Boolean, onFix: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.mintContainer).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BandPreview()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val ok = state == LiftLogCard.READY || state == LiftLogCard.ACTIVE
            Row(
                Modifier.height(26.dp).clip(CircleShape).background(c.surface).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(if (ok) R.drawable.ic_check_circle else R.drawable.ic_error), null, Modifier.size(14.dp), tint = c.onMintContainer)
                Text(
                    stringResource(
                        when (state) {
                            LiftLogCard.READY -> R.string.bandsettings_liftlog_ready
                            LiftLogCard.ACTIVE -> R.string.bandsettings_liftlog_active
                            LiftLogCard.MISSING -> R.string.bandsettings_liftlog_missing
                            LiftLogCard.NO_APP -> R.string.bandsettings_liftlog_no_app
                            LiftLogCard.NO_ACCESS -> R.string.bandsettings_liftlog_no_access
                        },
                    ),
                    style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
                    color = c.onMintContainer,
                )
            }
            Text(stringResource(R.string.bandsettings_liftlog_hero), style = Omb.text.cardTitle.copy(fontSize = 20.sp, lineHeight = 25.sp), color = c.onMintContainer)
            Text(
                stringResource(
                    when (state) {
                        LiftLogCard.READY -> if (autoOpen) R.string.bandsettings_liftlog_body_ready else R.string.bandsettings_liftlog_body_manual
                        LiftLogCard.ACTIVE -> R.string.bandsettings_liftlog_body_active
                        LiftLogCard.MISSING -> when {
                            appsUnavailable -> R.string.band_apps_unavailable_body
                            canInstall -> R.string.bandsettings_liftlog_body_missing
                            else -> R.string.bandsettings_liftlog_body_missing_no_file
                        }
                        LiftLogCard.NO_APP -> R.string.bandsettings_liftlog_body_no_app
                        LiftLogCard.NO_ACCESS -> R.string.bandsettings_liftlog_body_no_access
                    },
                ),
                style = Omb.text.rowSub.copy(lineHeight = 19.sp),
                color = c.onMintContainer,
            )
            when (state) {
                LiftLogCard.MISSING -> if (canInstall) {
                    PillButton(
                        stringResource(R.string.bandsettings_nav_install),
                        onFix,
                        enabled = !busy,
                        icon = R.drawable.ic_upload_file,
                        container = c.onMintContainer,
                        content = c.mintContainer,
                    )
                }
                LiftLogCard.NO_ACCESS -> PillButton(stringResource(if (blocked) R.string.settings_perms_app_info else R.string.alerts_allow), onFix, container = c.onMintContainer, content = c.mintContainer)
                else -> Unit
            }
        }
    }
}

/** A drawing of the band showing a set, as the LiftLog band app does. */
@Composable
private fun BandPreview() {
    val c = Omb.colors
    val units = LocalUnits.current
    Box(Modifier.width(124.dp).height(200.dp).clip(RoundedCornerShape(44.dp)).background(c.text).padding(8.dp)) {
        Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(36.dp)).background(c.inverseSurface).padding(horizontal = 10.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.bandsettings_liftlog_preview_exercise), style = Omb.text.rowTitle, color = c.inverseOnSurface, textAlign = TextAlign.Center)
            Text(stringResource(R.string.bandsettings_liftlog_preview_set), style = Omb.text.meta, color = c.mintContainer)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(52.dp).clip(CircleShape).background(c.mintContainer), contentAlignment = Alignment.Center) {
                Text("8", style = Omb.text.figureM.copy(fontSize = 24.sp, lineHeight = 26.sp), color = c.onMintContainer)
            }
            Spacer(Modifier.weight(1f))
            Text(
                stringResource(if (units.imperial) R.string.bandsettings_liftlog_preview_weight_imperial else R.string.bandsettings_liftlog_preview_weight),
                style = Omb.text.meta,
                color = c.inverseOnSurface,
            )
        }
    }
}
