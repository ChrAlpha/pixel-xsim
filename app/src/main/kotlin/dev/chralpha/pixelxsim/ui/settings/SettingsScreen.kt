package dev.chralpha.pixelxsim.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.BuildConfig
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.ipc.DaemonConnectionState
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.autoRepairLabelRes
import dev.chralpha.pixelxsim.ui.callingSim
import dev.chralpha.pixelxsim.ui.components.ActionRow
import dev.chralpha.pixelxsim.ui.components.ConfirmDialog
import dev.chralpha.pixelxsim.ui.components.NavigationRow
import dev.chralpha.pixelxsim.ui.components.SettingsGroup
import dev.chralpha.pixelxsim.ui.components.SettingsRow
import dev.chralpha.pixelxsim.ui.components.StatusPill
import dev.chralpha.pixelxsim.ui.components.SwitchRow
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.components.ValueRow
import dev.chralpha.pixelxsim.ui.components.XsimDimens
import dev.chralpha.pixelxsim.ui.components.XsimScreen
import dev.chralpha.pixelxsim.ui.formatDuration
import dev.chralpha.pixelxsim.ui.label
import dev.chralpha.pixelxsim.ui.rememberNow
import dev.chralpha.pixelxsim.ui.shell.LocalPlatformActions
import dev.chralpha.pixelxsim.ui.shell.Navigator
import dev.chralpha.pixelxsim.ui.sim
import dev.chralpha.pixelxsim.ui.updatedAgo

private const val SOURCE_URL = "https://github.com/ChrAlpha/pixel-xsim"

/**
 * The Settings tab, Pixel Settings style: the daemon, repair, SIM roles, recovery, app integrations, diagnostics
 * and about. Daemon-backed groups appear only while a current daemon reports a snapshot; an outdated daemon can
 * only be stopped.
 */
@Composable
fun SettingsScreen(
    state: AppUiState,
    actions: AppActions,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val now = rememberNow()
    val snapshot = state.snapshot
    XsimScreen(
        title = stringResource(R.string.nav_settings),
        modifier = modifier,
        subtitle = snapshot?.let { updatedAgo(it.timestampMs, now) },
        actions = { StatusPill(state, actions::fixNow, navigator::openConfirmSims) },
        refreshing = state.refreshing,
        onRefresh = actions::refresh,
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= WideWidth
            val daemonSections: @Composable () -> Unit = {
                state.connected?.let { DaemonGroup(state, it, actions, now) }
                if (state.usable && snapshot != null) {
                    RepairGroups(state, snapshot, actions)
                    SimsGroup(snapshot, navigator)
                }
            }
            val appSections: @Composable () -> Unit = {
                if (state.usable && snapshot != null) RecoveryGroups(state, snapshot, actions, navigator)
                AppGroup()
                DiagnosticsGroup(state)
                AboutGroup()
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(
                        start = XsimDimens.PagePadding,
                        end = XsimDimens.PagePadding,
                        bottom = XsimDimens.PagePadding,
                    ),
            ) {
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(XsimDimens.CardSpacing)) {
                        Sections(Modifier.weight(1f), daemonSections)
                        Sections(Modifier.weight(1f), appSections)
                    }
                } else {
                    Sections {
                        daemonSections()
                        appSections()
                    }
                }
            }
        }
    }
}

/** On wide windows the device-facing and app-facing sections sit side by side at roughly phone width each. */
private val WideWidth = 600.dp

@Composable
private fun Sections(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

@Composable
private fun DaemonGroup(
    state: AppUiState,
    connected: DaemonConnectionState.Connected,
    actions: AppActions,
    now: Long,
) {
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    val outdated =
        when {
            state.legacyDaemon -> stringResource(R.string.legacy_daemon)
            state.versionMismatch ->
                stringResource(R.string.version_mismatch, connected.versionCode, state.appVersionCode)
            else -> null
        }
    SettingsGroup(title = stringResource(R.string.settings_section_daemon)) {
        row {
            if (outdated == null) {
                StatRow(
                    stringResource(R.string.settings_daemon_status),
                    stringResource(R.string.settings_daemon_connected),
                    R.drawable.ic_check_circle,
                    live = true,
                )
            } else {
                NoticeRow(
                    stringResource(R.string.settings_daemon_outdated),
                    Tone.WARNING,
                    R.drawable.ic_warning,
                    body = outdated,
                )
            }
        }
        row {
            StatRow(
                stringResource(R.string.settings_daemon_uptime),
                formatDuration(now - connected.startTimeMs),
                R.drawable.ic_schedule,
            )
        }
        row {
            StatRow(
                stringResource(R.string.settings_daemon_process),
                stringResource(R.string.settings_daemon_process_value, connected.pid, connected.uid),
                R.drawable.ic_developer_mode,
            )
        }
        row {
            StatRow(
                stringResource(R.string.settings_daemon_version),
                connected.versionCode.toString(),
                R.drawable.ic_info,
            )
        }
        row {
            ActionRow(
                stringResource(R.string.settings_stop),
                onClick = { confirmStop = true },
                summary = stringResource(R.string.settings_stop_summary),
                icon = R.drawable.ic_power_settings_new,
                enabled = !state.busy,
                destructive = true,
                trailing = busyTrailing(state.pending == PendingAction.Stop),
            )
        }
    }
    if (confirmStop) {
        ConfirmDialog(
            title = stringResource(R.string.settings_stop_title),
            text = stringResource(R.string.settings_stop_text),
            confirmLabel = stringResource(R.string.settings_stop_confirm),
            onConfirm = {
                confirmStop = false
                actions.stopDaemon()
            },
            onDismiss = { confirmStop = false },
            destructive = true,
            confirmEnabled = !state.busy,
        )
    }
}

@Composable
private fun RepairGroups(
    state: AppUiState,
    snapshot: DaemonSnapshot,
    actions: AppActions,
) {
    val enabled = snapshot.watchdogEnabled
    SettingsGroup(
        title = stringResource(R.string.settings_section_repair),
        footer = stringResource(R.string.settings_auto_repair_scope),
    ) {
        row {
            SwitchRow(
                title = stringResource(R.string.settings_auto_repair),
                checked = enabled,
                onCheckedChange = actions::setAutoRepair,
                summary =
                    if (!enabled && !state.pairConfirmed) {
                        stringResource(R.string.settings_auto_repair_needs_pair)
                    } else {
                        stringResource(autoRepairLabelRes(enabled, snapshot.watchdogHealth))
                    },
                icon = R.drawable.ic_autorenew,
                enabled = state.canRepair || (state.available && enabled),
                busy = state.pending == PendingAction.AutoRepair,
                // The summary carries the live repair state.
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    SettingsGroup {
        row {
            ActionRow(
                stringResource(R.string.issue_action_repair),
                onClick = actions::fixNow,
                summary = stringResource(R.string.settings_repair_now_summary),
                icon = R.drawable.ic_build,
                enabled = state.canRepair,
                trailing = busyTrailing(state.pending == PendingAction.FixNow),
            )
        }
        row {
            ActionRow(
                stringResource(R.string.settings_kick),
                onClick = actions::kickIwlan,
                summary = stringResource(R.string.settings_kick_summary),
                icon = R.drawable.ic_sync,
                enabled = state.canRepair,
                trailing = busyTrailing(state.pending == PendingAction.KickIwlan),
            )
        }
    }
    VpnGroup(state, snapshot, actions)
}

@Composable
private fun VpnGroup(
    state: AppUiState,
    snapshot: DaemonSnapshot,
    actions: AppActions,
) {
    val exclusion = snapshot.vpnByGoogleExcludesIwlan
    val error = snapshot.vpnExclusionError
    val thirdParty =
        snapshot.vpns
            .filter { it.coversUid1000 && it.ownerPackage != CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE }
            .map { it.ownerPackage }
            .distinct()
    if (exclusion == null && error == null && thirdParty.isEmpty()) return
    val platform = LocalPlatformActions.current
    SettingsGroup(title = stringResource(R.string.settings_section_vpn)) {
        if (exclusion != null) {
            row {
                SwitchRow(
                    title = stringResource(R.string.settings_vpn_exclusion),
                    checked = exclusion,
                    onCheckedChange = actions::setGoogleVpnExclusion,
                    summary = stringResource(R.string.settings_vpn_exclusion_summary),
                    icon = R.drawable.ic_vpn_lock,
                    enabled = state.canRepair,
                    busy = state.pending == PendingAction.VpnExclusion,
                )
            }
        }
        if (error != null) {
            row {
                NoticeRow(
                    stringResource(R.string.settings_vpn_error),
                    Tone.BAD,
                    R.drawable.ic_error,
                    details = error,
                )
            }
        }
        thirdParty.forEach { owner ->
            row {
                val copyLabel = stringResource(R.string.settings_copy_iwlan)
                NoticeRow(
                    stringResource(R.string.problem_third_party_vpn, owner),
                    Tone.WARNING,
                    R.drawable.ic_warning,
                    body = stringResource(R.string.settings_third_party_vpn_tip),
                    trailing = {
                        IconButton(onClick = { platform.copy(copyLabel, CarrierConfigSpec.IWLAN_PACKAGE) }) {
                            Icon(painterResource(R.drawable.ic_content_copy), contentDescription = copyLabel)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SimsGroup(
    snapshot: DaemonSnapshot,
    navigator: Navigator,
) {
    SettingsGroup(title = stringResource(R.string.settings_section_sims)) {
        snapshot.subs.forEach { sim ->
            row {
                NavigationRow(
                    sim.label(),
                    onClick = { navigator.openSim(sim.subId) },
                    summary = stringResource(snapshot.roleOf(sim)),
                    icon = R.drawable.ic_sim_card,
                )
            }
        }
        row {
            NavigationRow(
                stringResource(R.string.settings_confirm_sims),
                onClick = navigator::openConfirmSims,
                summary =
                    snapshot.callingSim?.let { stringResource(R.string.settings_confirm_sims_set, it.displayName) }
                        ?: stringResource(R.string.settings_confirm_sims_unset),
                icon = R.drawable.ic_swap_horiz,
            )
        }
    }
}

private fun DaemonSnapshot.roleOf(sim: SimStatus): Int =
    when (sim.subId) {
        defaultDataSubId -> R.string.role_data
        confirmedCallingSubId -> R.string.role_calling
        else -> R.string.role_unassigned
    }

@Composable
private fun RecoveryGroups(
    state: AppUiState,
    snapshot: DaemonSnapshot,
    actions: AppActions,
    navigator: Navigator,
) {
    SettingsGroup(
        title = stringResource(R.string.settings_section_recovery),
        footer = stringResource(R.string.settings_restore_scope),
    ) {
        row {
            ActionRow(
                stringResource(R.string.settings_restore),
                onClick = actions::restoreChanges,
                summary = stringResource(R.string.settings_restore_summary),
                icon = R.drawable.ic_settings_backup_restore,
                enabled = state.available,
                trailing = busyTrailing(state.pending == PendingAction.Restore),
            )
        }
    }
    if (snapshot.managedCarrierRoles.isEmpty()) return
    SettingsGroup(
        title = stringResource(R.string.settings_section_carrier),
        footer = stringResource(R.string.settings_carrier_scope),
    ) {
        snapshot.managedCarrierRoles.forEach { (subId, data) ->
            row {
                val role =
                    stringResource(if (data) R.string.settings_carrier_data else R.string.settings_carrier_calling)
                val sim = snapshot.sim(subId)
                if (sim == null) {
                    SettingsRow(
                        stringResource(R.string.settings_subscription, subId),
                        summary = role,
                        icon = R.drawable.ic_cell_tower,
                    )
                } else {
                    NavigationRow(
                        sim.label(),
                        onClick = { navigator.openSim(subId) },
                        summary = role,
                        icon = R.drawable.ic_cell_tower,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppGroup() {
    val platform = LocalPlatformActions.current
    val locale = LocalConfiguration.current.locales[0]
    SettingsGroup(title = stringResource(R.string.settings_section_app)) {
        row {
            NavigationRow(
                stringResource(R.string.settings_notifications),
                onClick = platform.openNotificationSettings,
                summary = stringResource(R.string.settings_notifications_summary),
                icon = R.drawable.ic_notifications,
                trailingIcon = R.drawable.ic_open_in_new,
            )
        }
        row {
            NavigationRow(
                stringResource(R.string.settings_language),
                onClick = platform.openLanguageSettings,
                summary = locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) },
                icon = R.drawable.ic_language,
                trailingIcon = R.drawable.ic_open_in_new,
            )
        }
    }
}

@Composable
private fun DiagnosticsGroup(state: AppUiState) {
    val platform = LocalPlatformActions.current
    val clock = LocalClock.current
    val device = remember { DeviceInfo.current() }
    val subject = stringResource(R.string.settings_diagnostics_subject)
    SettingsGroup(
        title = stringResource(R.string.settings_section_diagnostics),
        footer = stringResource(R.string.settings_diagnostics_footer),
    ) {
        row {
            ActionRow(
                stringResource(R.string.settings_share_diagnostics),
                onClick = { platform.share(subject, diagnosticsReport(device, state, clock())) },
                icon = R.drawable.ic_share,
            )
        }
        row {
            ActionRow(
                stringResource(R.string.settings_copy_diagnostics),
                onClick = { platform.copy(subject, diagnosticsReport(device, state, clock())) },
                icon = R.drawable.ic_content_copy,
            )
        }
    }
}

@Composable
private fun AboutGroup() {
    val uriHandler = LocalUriHandler.current
    SettingsGroup(title = stringResource(R.string.settings_section_about)) {
        row { ValueRow(stringResource(R.string.settings_version), BuildConfig.VERSION_NAME, icon = R.drawable.ic_info) }
        row {
            NavigationRow(
                stringResource(R.string.settings_source),
                // Throws when no app handles the link; like PlatformActions, a missing handler is a no-op.
                onClick = { runCatching { uriHandler.openUri(SOURCE_URL) } },
                summary = SOURCE_URL.removePrefix("https://"),
                icon = R.drawable.ic_code,
                trailingIcon = R.drawable.ic_open_in_new,
            )
        }
        row {
            ValueRow(
                stringResource(R.string.settings_license),
                stringResource(R.string.settings_license_value),
                icon = R.drawable.ic_license,
            )
        }
    }
}
