package dev.chralpha.pixelxsim.ui.sim

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.components.BusyIndicator
import dev.chralpha.pixelxsim.ui.components.EmptyState
import dev.chralpha.pixelxsim.ui.components.NavigationRow
import dev.chralpha.pixelxsim.ui.components.SettingsGroup
import dev.chralpha.pixelxsim.ui.components.SettingsRow
import dev.chralpha.pixelxsim.ui.components.XsimScreen
import dev.chralpha.pixelxsim.ui.dataSim
import dev.chralpha.pixelxsim.ui.label
import dev.chralpha.pixelxsim.ui.shell.LocalPlatformActions
import dev.chralpha.pixelxsim.ui.shell.Navigator

/**
 * F1: the user confirms which SIM receives backup calls. The data SIM is always the system default data SIM;
 * a SIM still carrying overrides from the opposite role cannot be chosen until it is reset (F5).
 */
@Composable
fun ConfirmSimsScreen(
    state: AppUiState,
    actions: AppActions,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val snapshot = state.snapshot
    XsimScreen(title = stringResource(R.string.sim_confirm_title), modifier = modifier, onBack = navigator::back) {
        if (snapshot == null || snapshot.subs.size < 2) {
            EmptyState(
                R.drawable.ic_sim_card,
                stringResource(R.string.sim_confirm_need_two),
                Modifier.padding(it),
                body = stringResource(R.string.sim_confirm_need_two_body),
            )
        } else {
            SimPage(it) { PairForm(snapshot, state, actions, navigator) }
        }
    }
}

@Composable
private fun PairForm(
    snapshot: DaemonSnapshot,
    state: AppUiState,
    actions: AppActions,
    navigator: Navigator,
) {
    val platform = LocalPlatformActions.current
    val data = snapshot.dataSim
    val candidates = data?.let(snapshot::callingCandidates).orEmpty()
    var chosen by rememberSaveable { mutableStateOf<Int?>(null) }
    var submitted by rememberSaveable { mutableStateOf<Int?>(null) }
    val selected = selectedCandidate(candidates, chosen, snapshot.confirmedCallingSubId)
    LaunchedEffect(submitted, snapshot.confirmedCallingSubId) {
        if (submitted != null && submitted == snapshot.confirmedCallingSubId) navigator.back()
    }
    Text(
        stringResource(R.string.sim_confirm_intro),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SettingsGroup(
        title = stringResource(R.string.role_data),
        footer = stringResource(R.string.sim_confirm_data_footer),
    ) {
        row {
            if (data == null) {
                SettingsRow(
                    stringResource(R.string.sim_confirm_no_data),
                    summary = stringResource(R.string.sim_confirm_no_data_summary),
                    icon = SimRole.DATA.icon,
                )
            } else {
                SettingsRow(
                    data.label(),
                    summary = stringResource(R.string.sim_role_data_summary),
                    icon = SimRole.DATA.icon,
                )
            }
        }
        row {
            NavigationRow(
                stringResource(R.string.sim_change_in_settings),
                onClick = platform.openNetworkSettings,
                icon = R.drawable.ic_swap_horiz,
                trailingIcon = R.drawable.ic_open_in_new,
            )
        }
    }
    if (data == null) return
    SettingsGroup(
        Modifier.selectableGroup(),
        title = stringResource(R.string.role_calling),
        footer = stringResource(R.string.sim_confirm_footer),
    ) {
        candidates.forEach { candidate ->
            row {
                CandidateRow(
                    candidate,
                    selected = candidate == selected,
                    current = candidate.sim.subId == snapshot.confirmedCallingSubId,
                    onSelect = { chosen = candidate.sim.subId },
                    onReview = navigator::openSim,
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
        Button(
            onClick = {
                val calling = selected?.sim?.subId ?: return@Button
                submitted = calling
                actions.confirmPair(data.subId, calling)
            },
            enabled = state.available && selected != null && selected.sim.subId != snapshot.confirmedCallingSubId,
            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        ) {
            if (state.pending == PendingAction.ConfirmPair) {
                BusyIndicator(Modifier.size(ButtonDefaults.IconSize))
            } else {
                Icon(
                    painterResource(R.drawable.ic_check_circle),
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
            }
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.sim_confirm))
        }
    }
}

/** One possible calling SIM. Selection shows as a check mark; a conflicting SIM explains itself and links out. */
@Composable
private fun CandidateRow(
    candidate: CallingCandidate,
    selected: Boolean,
    current: Boolean,
    onSelect: () -> Unit,
    onReview: (Int) -> Unit,
) {
    val sim = candidate.sim
    Column {
        SettingsRow(
            sim.label(),
            modifier =
                Modifier.selectable(
                    selected,
                    enabled = candidate.selectable,
                    role = Role.RadioButton,
                    onClick = onSelect,
                ),
            summary = stringResource(R.string.sim_role_calling_summary).takeIf { current },
            icon = R.drawable.ic_sim_card,
            enabled = candidate.selectable,
            trailing =
                if (candidate.selectable) {
                    {
                        Icon(
                            painterResource(if (selected) R.drawable.ic_check_circle_filled else R.drawable.ic_circle),
                            contentDescription = null,
                            tint =
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }
                } else {
                    null
                },
        )
        if (!candidate.selectable) {
            Text(
                stringResource(R.string.sim_role_conflict, sim.displayName),
                modifier = Modifier.padding(start = 56.dp, end = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Text buttons pad their label by 12 dp; start them 12 dp early so labels line up with the text.
            Column(Modifier.padding(start = 44.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)) {
                candidate.conflicts.forEach { affected ->
                    TextButton(
                        onClick = { onReview(affected.subId) },
                        contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                    ) {
                        Text(stringResource(R.string.sim_conflict_open, affected.label()))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Icon(
                            painterResource(R.drawable.ic_chevron_right),
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                    }
                }
            }
        }
    }
}
