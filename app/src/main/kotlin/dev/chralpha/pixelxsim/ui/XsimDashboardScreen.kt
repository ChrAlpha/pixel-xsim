package dev.chralpha.pixelxsim.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.BuildConfig
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.ipc.DaemonConnectionState

@Composable
fun DashboardScreen(
    state: DashboardState,
    modifier: Modifier = Modifier,
    onGrantPermissions: () -> Unit,
    onPair: () -> Unit,
    onManualPair: () -> Unit,
    onStartWireless: (ResolvedEndpoint) -> Unit,
    onReconnect: () -> Unit,
    usbCommand: String,
    onFixAll: () -> Unit,
    onKick: () -> Unit,
    onWatchdog: (Boolean) -> Unit,
    onGoogleVpn: (Boolean) -> Unit,
    onSwitches: (Int, Boolean, Boolean) -> Unit,
    onStop: () -> Unit,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val connected = state.connection as? DaemonConnectionState.Connected
                Text(
                    if (connected ==
                        null
                    ) {
                        stringResource(R.string.disconnected)
                    } else {
                        stringResource(R.string.connected)
                    },
                    style = MaterialTheme.typography.titleLarge,
                )
                if (connected == null) {
                    Text(stringResource(R.string.activation_guide))
                    Button(onClick = onGrantPermissions, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.grant_permissions))
                    }
                    state.endpoint?.let { endpoint ->
                        Button(onClick = { onStartWireless(endpoint) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.start_daemon_endpoint, endpoint.host, endpoint.port))
                        }
                    }
                    Button(
                        onClick = onPair,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.pair_wireless)) }
                    OutlinedButton(onClick = onManualPair, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.manual_pair))
                    }
                    OutlinedButton(onClick = onReconnect, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.reconnect_daemon))
                    }
                    if (state.connection is DaemonConnectionState.Connecting) {
                        LinearProgressIndicator(
                            Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    val diagnosis = state.snapshot?.let(DiagnosticsSummary::evaluate)
                    diagnosis?.let { banner ->
                        Text(
                            if (banner.healthy) {
                                stringResource(
                                    R.string.backup_calling_healthy,
                                )
                            } else {
                                stringResource(R.string.backup_calling_needs_attention)
                            },
                            color =
                                if (banner.healthy) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            stringResource(
                                R.string.calling_data_sim,
                                banner.callingSimName ?: "—",
                                banner.dataSimName ?: "—",
                                banner.imsTech.name,
                            ),
                        )
                        banner.problems.forEach { Text("• ${problemText(it)}") }
                    }
                    if (connected.versionCode != BuildConfig.VERSION_CODE) {
                        Text(
                            stringResource(R.string.version_mismatch, connected.versionCode, BuildConfig.VERSION_CODE),
                            color = MaterialTheme.colorScheme.error,
                        )
                        Button(onClick = onStop) { Text(stringResource(R.string.restart_daemon)) }
                    }
                    Button(
                        onClick = onFixAll,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.fix_all)) }
                    OutlinedButton(
                        onClick = onKick,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.kick_iwlan)) }
                    Text(stringResource(R.string.daemon_identity, connected.pid, connected.uid))
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (state.connection is DaemonConnectionState.Disconnected && state.endpoint == null) {
            Text(stringResource(R.string.wireless_pairing_hint), style = MaterialTheme.typography.bodySmall)
        }
        state.snapshot?.let { snapshot ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.sim_cards), style = MaterialTheme.typography.titleLarge)
                    snapshot.subs.forEach { SimCard(it, onSwitches) }
                }
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.vpn_iwlan), style = MaterialTheme.typography.titleLarge)
                    snapshot.vpns.forEach { vpn ->
                        Text(
                            "${vpn.ownerPackage} · UID ${vpn.ownerUid}" +
                                if (vpn.coversUid1000) " · ${stringResource(R.string.covers_system_uid)}" else "",
                        )
                    }
                    snapshot.vpnExclusionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    val exclusion = snapshot.vpnByGoogleExcludesIwlan
                    if (exclusion != null) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(stringResource(R.string.google_vpn_exclusion), Modifier.weight(1f))
                            Switch(checked = exclusion, onCheckedChange = onGoogleVpn)
                        }
                    }
                    Text(stringResource(R.string.third_party_vpn_tip))
                }
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.daemon_event_log), style = MaterialTheme.typography.titleLarge)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(stringResource(R.string.watchdog), Modifier.weight(1f))
                        Switch(checked = snapshot.watchdogEnabled, onCheckedChange = onWatchdog)
                    }
                    Text(stringResource(R.string.daemon_health, snapshot.watchdogHealth, snapshot.totalRecoveries))
                    state.events.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    val context = androidx.compose.ui.platform.LocalContext.current
                    OutlinedButton(onClick = {
                        context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                            android.content.ClipData.newPlainText("Pixel XSIM log", state.events.joinToString("\n")),
                        )
                    }) { Text(stringResource(R.string.copy_log)) }
                    OutlinedButton(onClick = onStop) { Text(stringResource(R.string.stop_daemon)) }
                }
            }
        }
        state.connection.let { connection ->
            if (connection is DaemonConnectionState.Connected) {
                OutlinedButton(
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.stop_daemon)) }
            }
        }
        if (usbCommand.isNotEmpty() && state.connection !is DaemonConnectionState.Connected) {
            UsbCommandCard(
                command = usbCommand,
            )
        }
    }
}

@Composable
private fun SimCard(
    sim: SimStatus,
    onSwitches: (Int, Boolean, Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "${sim.displayName} · ${if (sim.isDefaultData) {
                stringResource(
                    R.string.data_role,
                )
            } else {
                stringResource(R.string.calling_role)
            }}",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(stringResource(R.string.sim_slot_sub, sim.slotIndex, sim.subId))
        Text(stringResource(R.string.force_home_status, sim.forceHomeNetwork?.toString() ?: "—"))
        if (sim.missingCarrierConfigKeys.isNotEmpty()) {
            Text(stringResource(R.string.missing_carrier_keys, sim.missingCarrierConfigKeys.joinToString()))
        }
        Text(stringResource(R.string.ims_technology, sim.imsTechCode))
        if (!sim.isDefaultData) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.auto_data_switch), Modifier.weight(1f))
                Switch(checked = sim.autoDataSwitchEnabled == true, onCheckedChange = {
                    onSwitches(
                        sim.subId,
                        it,
                        sim.crossSimEnabled == true,
                    )
                })
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.cross_sim), Modifier.weight(1f))
                Switch(checked = sim.crossSimEnabled == true, onCheckedChange = {
                    onSwitches(
                        sim.subId,
                        sim.autoDataSwitchEnabled == true,
                        it,
                    )
                })
            }
        }
        sim.iwlan?.let {
            Text(
                stringResource(
                    R.string.iwlan_state,
                    it.networkConnected,
                    it.epdgConnected,
                    it.ikeNetwork ?: "—",
                ),
            )
        }
        sim.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    HorizontalDivider()
}

@Composable
private fun UsbCommandCard(command: String) {
    var expanded by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.start_usb)) }
            if (expanded) {
                Text(command, style = MaterialTheme.typography.bodySmall)
                val context = androidx.compose.ui.platform.LocalContext.current
                OutlinedButton(onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("adb", command))
                }) { Text(stringResource(R.string.copy_command)) }
            }
        }
    }
}

@Composable
fun ManualPairDialog(
    onDismiss: () -> Unit,
    onSubmit: (String, Int, String, ResolvedEndpoint?) -> Unit,
) {
    var endpoint by remember { mutableStateOf("") }
    var connectEndpoint by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val invalidPairAddress = stringResource(R.string.error_invalid_pair_address)
    val invalidConnectionAddress = stringResource(R.string.error_invalid_connection_address)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manual_pair)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    endpoint,
                    { endpoint = it },
                    label = { Text(stringResource(R.string.host_port)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    connectEndpoint,
                    { connectEndpoint = it },
                    label = { Text(stringResource(R.string.connection_host_port_optional)) },
                    singleLine = true,
                )
                OutlinedTextField(code, {
                    code = it.filter(Char::isDigit).take(6)
                }, label = { Text(stringResource(R.string.pairing_code)) }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val split = endpoint.substringBeforeLast(':', "")
                val port = endpoint.substringAfterLast(':', "").toIntOrNull()
                if (split.isBlank() || port == null || port !in 1..65535 ||
                    code.length != 6
                ) {
                    error = invalidPairAddress
                } else {
                    val connectHost = connectEndpoint.substringBeforeLast(':', "")
                    val connectPort = connectEndpoint.substringAfterLast(':', "").toIntOrNull()
                    val resolvedConnection =
                        if (connectEndpoint.isBlank()) {
                            null
                        } else if (connectHost.isBlank() || connectPort == null || connectPort !in 1..65535) {
                            error = invalidConnectionAddress
                            return@TextButton
                        } else {
                            ResolvedEndpoint(connectHost.removePrefix("[").removeSuffix("]"), checkNotNull(connectPort))
                        }
                    onSubmit(split.removePrefix("[").removeSuffix("]"), port, code, resolvedConnection)
                }
            }) { Text(stringResource(R.string.submit_code)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun problemText(problem: ProblemReason): String =
    when (problem) {
        ProblemReason.MissingDataForceHome -> stringResource(R.string.problem_data_force_home)
        ProblemReason.MissingCallingCarrierConfig -> stringResource(R.string.problem_carrier_config)
        ProblemReason.AutoDataSwitchOff -> stringResource(R.string.problem_auto_data)
        ProblemReason.CrossSimOff -> stringResource(R.string.problem_cross_sim)
        ProblemReason.VpnByGoogleBlocksIwlan -> stringResource(R.string.problem_google_vpn)
        is ProblemReason.ThirdPartyVpnBlocksIwlan ->
            stringResource(
                R.string.problem_third_party_vpn,
                problem.packageName,
            )
        ProblemReason.IwlanNetworkDown -> stringResource(R.string.problem_iwlan_down)
        ProblemReason.EpdgTunnelDown -> stringResource(R.string.problem_epdg_down)
        ProblemReason.ImsNotRegistered -> stringResource(R.string.problem_ims_unregistered)
        ProblemReason.SingleSimOnly -> stringResource(R.string.problem_single_sim)
    }
