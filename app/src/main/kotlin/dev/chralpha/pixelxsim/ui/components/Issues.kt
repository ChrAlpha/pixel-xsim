package dev.chralpha.pixelxsim.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.DiagnosticsSummary
import dev.chralpha.pixelxsim.ui.ProblemReason
import dev.chralpha.pixelxsim.ui.theme.XsimTheme

/** Problems for the current snapshot, or null when there is nothing to judge yet. */
fun AppUiState.problems(): List<ProblemReason>? =
    snapshot
        ?.takeIf {
            usable
        }?.let { DiagnosticsSummary.evaluate(it).problems }

/** Problems the daemon's repair can address; the rest need the user. */
val ProblemReason.repairable: Boolean
    get() = this !is ProblemReason.ThirdPartyVpnBlocksIwlan && this != ProblemReason.SingleSimOnly

@Composable
fun problemTitle(problem: ProblemReason): String =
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

@Composable
fun problemHint(problem: ProblemReason): String =
    stringResource(
        when (problem) {
            ProblemReason.MissingDataForceHome -> R.string.problem_data_force_home_hint
            ProblemReason.MissingCallingCarrierConfig -> R.string.problem_carrier_config_hint
            ProblemReason.AutoDataSwitchOff -> R.string.problem_auto_data_hint
            ProblemReason.CrossSimOff -> R.string.problem_cross_sim_hint
            ProblemReason.VpnByGoogleBlocksIwlan -> R.string.problem_google_vpn_hint
            is ProblemReason.ThirdPartyVpnBlocksIwlan -> R.string.problem_third_party_vpn_hint
            ProblemReason.IwlanNetworkDown -> R.string.problem_iwlan_down_hint
            ProblemReason.EpdgTunnelDown -> R.string.problem_epdg_down_hint
            ProblemReason.ImsNotRegistered -> R.string.problem_ims_unregistered_hint
            ProblemReason.SingleSimOnly -> R.string.problem_single_sim_hint
        },
    )

/**
 * Top-app-bar status: a check when healthy, otherwise a pill carrying the issue count. Opens a sheet listing
 * every problem with its explanation and the action that addresses it.
 */
@Composable
fun StatusPill(
    state: AppUiState,
    onRepair: () -> Unit,
    onConfirmSims: () -> Unit,
) {
    val problems = state.problems() ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    val tone = if (problems.isEmpty()) Tone.GOOD else Tone.BAD
    val label =
        if (problems.isEmpty()) {
            stringResource(R.string.status_ok)
        } else {
            pluralStringResource(R.plurals.status_issues, problems.size, problems.size)
        }
    Surface(
        onClick = { open = true },
        shape = CircleShape,
        color = tone.role.container,
        contentColor = tone.role.onContainer,
        modifier = Modifier.padding(end = 8.dp).semantics { contentDescription = label },
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painterResource(
                    if (problems.isEmpty()) R.drawable.ic_check_circle_filled else R.drawable.ic_error_filled,
                ),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            if (problems.isNotEmpty()) Text(problems.size.toString(), style = MaterialTheme.typography.labelLarge)
        }
    }
    if (open) {
        IssueSheet(
            state = state,
            problems = problems,
            onDismiss = { open = false },
            onRepair = {
                open = false
                onRepair()
            },
            onConfirmSims = {
                open = false
                onConfirmSims()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IssueSheet(
    state: AppUiState,
    problems: List<ProblemReason>,
    onDismiss: () -> Unit,
    onRepair: () -> Unit,
    onConfirmSims: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = XsimTheme.surfaces.page) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.issues_title), style = MaterialTheme.typography.titleLarge)
            if (problems.isEmpty()) {
                EmptyState(R.drawable.ic_check_circle, stringResource(R.string.issues_empty))
            } else {
                SettingsGroup {
                    problems.forEach { problem ->
                        row {
                            SettingsRow(
                                problemTitle(problem),
                                summary = problemHint(problem),
                                icon = if (problem.repairable) R.drawable.ic_build else R.drawable.ic_info,
                            )
                        }
                    }
                }
            }
            val pairMissing = ProblemReason.SingleSimOnly in problems && (state.snapshot?.subs?.size ?: 0) >= 2
            val canRepairAny = problems.any { it.repairable } && state.canRepair
            if (pairMissing || canRepairAny) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (pairMissing) {
                        OutlinedButton(onClick = onConfirmSims, enabled = state.available) {
                            Text(stringResource(R.string.issue_action_confirm_sims))
                        }
                    }
                    if (canRepairAny) {
                        Button(onClick = onRepair) { Text(stringResource(R.string.issue_action_repair)) }
                    }
                }
            }
        }
    }
}
