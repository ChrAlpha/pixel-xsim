package dev.chralpha.pixelxsim.ui.sim

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.components.ActionRow
import dev.chralpha.pixelxsim.ui.components.BusyIndicator
import dev.chralpha.pixelxsim.ui.components.ConfirmDialog
import dev.chralpha.pixelxsim.ui.components.EmptyState
import dev.chralpha.pixelxsim.ui.components.NavigationRow
import dev.chralpha.pixelxsim.ui.components.SettingsGroup
import dev.chralpha.pixelxsim.ui.components.SettingsRow
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.components.ValueRow
import dev.chralpha.pixelxsim.ui.components.XsimDimens
import dev.chralpha.pixelxsim.ui.components.XsimScreen
import dev.chralpha.pixelxsim.ui.label
import dev.chralpha.pixelxsim.ui.labelRes
import dev.chralpha.pixelxsim.ui.rememberNow
import dev.chralpha.pixelxsim.ui.shell.LocalPlatformActions
import dev.chralpha.pixelxsim.ui.shell.Navigator
import dev.chralpha.pixelxsim.ui.sim
import dev.chralpha.pixelxsim.ui.updatedAgo

/**
 * One SIM: how calls and the network reach it now, its backup calling role, the calling switches it owns, and
 * the carrier settings Pixel XSIM manages on it, including the destructive reset (F4).
 */
@Composable
fun SimDetailScreen(
    subId: Int,
    state: AppUiState,
    actions: AppActions,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val snapshot = state.snapshot
    val sim = snapshot?.sim(subId)
    if (snapshot == null || sim == null) {
        XsimScreen(title = stringResource(R.string.sim_title), modifier = modifier, onBack = navigator::back) {
            EmptyState(
                R.drawable.ic_sim_card,
                stringResource(R.string.sim_missing),
                Modifier.padding(it),
                body = stringResource(R.string.sim_missing_body),
            )
        }
        return
    }
    val role = snapshot.roleOf(subId)
    val platform = LocalPlatformActions.current
    XsimScreen(
        title = sim.displayName,
        modifier = modifier,
        subtitle = stringResource(R.string.sim_label, stringResource(role.label), sim.slotIndex + 1),
        onBack = navigator::back,
        refreshing = state.refreshing,
        onRefresh = actions::refresh,
    ) { padding ->
        SimPage(padding) {
            StatusGroup(snapshot, sim)
            RoleGroup(role, navigator)
            if (role == SimRole.CALLING) SwitchesGroup(sim, state, actions)
            CarrierGroup(sim, role, snapshot.managedCarrierRoles[subId], state, actions)
            SettingsGroup(Modifier.padding(top = 16.dp)) {
                row {
                    NavigationRow(
                        stringResource(R.string.sim_open_settings),
                        onClick = { platform.openSimSettings(sim.subId) },
                        summary = stringResource(R.string.sim_open_settings_summary),
                        icon = R.drawable.ic_settings,
                        trailingIcon = R.drawable.ic_open_in_new,
                    )
                }
            }
        }
    }
}

/** Scrolling page body shared by the SIM screens. */
@Composable
internal fun SimPage(
    padding: PaddingValues,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(padding)
            .padding(start = XsimDimens.PagePadding, end = XsimDimens.PagePadding, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun StatusGroup(
    snapshot: DaemonSnapshot,
    sim: SimStatus,
) {
    val updated = updatedAgo(snapshot.timestampMs, rememberNow())
    SettingsGroup(title = stringResource(R.string.sim_status), footer = updated) {
        row {
            StatusRow(
                stringResource(R.string.sim_calls),
                R.drawable.ic_call,
                summary = stringResource(sim.callsLabel()),
                tone = sim.callsTone(),
            )
        }
        row {
            val generation = stringResource(sim.radioGeneration().labelRes())
            val operator = sim.operatorName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.unknown_value)
            StatusRow(
                stringResource(R.string.sim_network),
                R.drawable.ic_cell_tower,
                summary =
                    stringResource(
                        if (sim.roaming == true) R.string.sim_network_summary_roaming else R.string.sim_network_summary,
                        operator,
                        generation,
                    ),
                trailing = sim.signalLevel?.let { { SignalBars(it) } },
            )
        }
        sim.iwlan?.let { iwlan ->
            row {
                val tunnel = iwlan.tunnelState()
                StatusRow(
                    stringResource(R.string.sim_iwlan),
                    R.drawable.ic_wifi_calling,
                    summary = stringResource(tunnel.label),
                    tone = tunnel.tone,
                )
            }
        }
    }
}

@Composable
private fun RoleGroup(
    role: SimRole,
    navigator: Navigator,
) {
    val platform = LocalPlatformActions.current
    SettingsGroup(
        title = stringResource(R.string.sim_role),
        footer = if (role == SimRole.DATA) stringResource(R.string.sim_role_data_footer) else null,
    ) {
        row { SettingsRow(stringResource(role.label), summary = stringResource(role.summary), icon = role.icon) }
        when (role) {
            SimRole.DATA ->
                row {
                    NavigationRow(
                        stringResource(R.string.sim_change_data),
                        onClick = platform.openNetworkSettings,
                        icon = R.drawable.ic_swap_horiz,
                        trailingIcon = R.drawable.ic_open_in_new,
                    )
                }
            SimRole.UNASSIGNED ->
                row {
                    NavigationRow(
                        stringResource(R.string.sim_use_for_calling),
                        onClick = navigator::openConfirmSims,
                        icon = R.drawable.ic_phone_in_talk,
                    )
                }
            SimRole.CALLING -> Unit
        }
    }
}

/** F3: switch changes go through the daemon's journal; each call writes both values, keeping the other one. */
@Composable
private fun SwitchesGroup(
    sim: SimStatus,
    state: AppUiState,
    actions: AppActions,
) {
    val autoData = sim.autoDataSwitchEnabled
    val crossSim = sim.crossSimEnabled
    val enabled = state.canRepair && autoData != null && crossSim != null
    val busy = state.pending == PendingAction.SimSwitches(sim.subId)
    var changingAutoData by rememberSaveable { mutableStateOf(true) }
    val unknown = stringResource(R.string.sim_switch_unknown)
    SettingsGroup(
        title = stringResource(R.string.sim_switches),
        footer = stringResource(R.string.sim_switches_footer),
    ) {
        row {
            ProgressSwitchRow(
                stringResource(R.string.auto_data_switch),
                checked = autoData == true,
                onCheckedChange = {
                    changingAutoData = true
                    actions.setSimSwitches(sim.subId, it, crossSim == true)
                },
                summary = unknown.takeIf { autoData == null },
                icon = R.drawable.ic_swap_horiz,
                enabled = enabled,
                busy = busy && changingAutoData,
            )
        }
        row {
            ProgressSwitchRow(
                stringResource(R.string.cross_sim),
                checked = crossSim == true,
                onCheckedChange = {
                    changingAutoData = false
                    actions.setSimSwitches(sim.subId, autoData == true, it)
                },
                summary = unknown.takeIf { crossSim == null },
                icon = R.drawable.ic_phone_in_talk,
                enabled = enabled,
                busy = busy && !changingAutoData,
            )
        }
    }
}

/** Required CarrierConfig state, the role Pixel XSIM applied overrides for, and the reset (F4). */
@Composable
private fun CarrierGroup(
    sim: SimStatus,
    role: SimRole,
    managedAsData: Boolean?,
    state: AppUiState,
    actions: AppActions,
) {
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    var showKeys by rememberSaveable { mutableStateOf(false) }
    val missing = sim.missingCarrierConfigKeys
    val tone = sim.carrierTone(role)
    SettingsGroup(title = stringResource(R.string.sim_carrier), footer = stringResource(R.string.sim_carrier_footer)) {
        row {
            StatusRow(
                if (missing.isEmpty()) {
                    stringResource(R.string.sim_carrier_ok)
                } else {
                    pluralStringResource(R.plurals.sim_carrier_missing, missing.size, missing.size)
                },
                icon =
                    when (tone) {
                        Tone.GOOD -> R.drawable.ic_check_circle
                        Tone.NEUTRAL -> R.drawable.ic_info
                        else -> R.drawable.ic_warning
                    },
                tone = tone,
            )
        }
        row {
            ValueRow(
                stringResource(R.string.sim_overrides),
                stringResource(
                    when (managedAsData) {
                        true -> R.string.sim_overrides_data
                        false -> R.string.sim_overrides_calling
                        null -> R.string.sim_overrides_none
                    },
                ),
                icon = R.drawable.ic_build,
            )
        }
        if (missing.isNotEmpty()) {
            row {
                DisclosureRow(
                    stringResource(R.string.sim_technical_details),
                    expanded = showKeys,
                    onExpandedChange = { showKeys = it },
                    icon = R.drawable.ic_developer_mode,
                ) {
                    Column {
                        Text(
                            stringResource(R.string.sim_missing_keys),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        missing.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
        row {
            ActionRow(
                stringResource(R.string.sim_reset),
                onClick = { confirmReset = true },
                summary = stringResource(R.string.sim_reset_summary),
                icon = R.drawable.ic_restart_alt,
                enabled = state.available,
                destructive = true,
                trailing =
                    if (state.pending == PendingAction.ResetCarrier(sim.subId)) {
                        { BusyIndicator() }
                    } else {
                        null
                    },
            )
        }
    }
    if (confirmReset) {
        ConfirmDialog(
            title = stringResource(R.string.sim_reset_title, sim.label()),
            text = stringResource(R.string.sim_reset_warning),
            confirmLabel = stringResource(R.string.sim_reset_confirm),
            onConfirm = {
                confirmReset = false
                actions.resetCarrierConfig(sim.subId)
            },
            onDismiss = { confirmReset = false },
            destructive = true,
            confirmEnabled = state.available,
        )
    }
}
