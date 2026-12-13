package dev.chralpha.pixelxsim.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.components.BusyIndicator
import dev.chralpha.pixelxsim.ui.components.TechnicalDetails
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.components.role
import dev.chralpha.pixelxsim.ui.eventTitle
import dev.chralpha.pixelxsim.ui.label
import dev.chralpha.pixelxsim.ui.sim
import dev.chralpha.pixelxsim.ui.technicalDetail
import dev.chralpha.pixelxsim.ui.theme.XsimTheme

/** How one restore or reset step ended, as the results dialog presents it. */
internal enum class RecoveryOutcome(
    val tone: Tone,
    @DrawableRes val icon: Int,
    @StringRes val label: Int,
) {
    DONE(Tone.GOOD, R.drawable.ic_check_circle, R.string.settings_outcome_done),

    /** Restore found no recorded switch or VPN change. */
    NOTHING(Tone.NEUTRAL, R.drawable.ic_info, R.string.settings_outcome_nothing),

    /** Restore leaves carrier settings in place; the SIM's own reset clears them. */
    KEPT(Tone.WARNING, R.drawable.ic_warning, R.string.settings_outcome_kept),
    FAILED(Tone.BAD, R.drawable.ic_error, R.string.event_failed),
}

internal fun HealEvent.recoveryOutcome(): RecoveryOutcome =
    when {
        op == "carrier_config" -> RecoveryOutcome.KEPT
        op == "restore" -> RecoveryOutcome.NOTHING
        ok -> RecoveryOutcome.DONE
        else -> RecoveryOutcome.FAILED
    }

/**
 * Results of "Restore recorded changes" or a SIM's carrier settings reset, one row per daemon step. After a
 * restore the user may continue to uninstall: the daemon stops first, and only once automatic repair is off.
 * Rendered by the shell whenever [AppUiState.recovery] is set.
 */
@Composable
fun RecoveryDialog(
    state: AppUiState,
    actions: AppActions,
) {
    val result = state.recovery ?: return
    val restore = result.resetSubId == null
    val done: @Composable () -> Unit = {
        TextButton(onClick = actions::dismissRecovery) { Text(stringResource(R.string.done)) }
    }
    AlertDialog(
        onDismissRequest = actions::dismissRecovery,
        containerColor = XsimTheme.surfaces.card,
        title = {
            Text(
                stringResource(if (restore) R.string.settings_restore_results else R.string.settings_reset_results),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    result.events.forEachIndexed { index, event ->
                        RecoveryEventRow(event, state.snapshot, segmentShape(index, result.events.size))
                    }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (restore) Text(stringResource(R.string.settings_uninstall_scope))
            }
        },
        confirmButton = {
            if (restore) {
                val enabled = state.available && state.snapshot?.watchdogEnabled == false
                TextButton(onClick = actions::prepareUninstall, enabled = enabled) {
                    if (state.pending == PendingAction.Uninstall) {
                        BusyIndicator()
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        stringResource(R.string.settings_uninstall),
                        color = if (enabled) MaterialTheme.colorScheme.error else Color.Unspecified,
                    )
                }
            } else {
                done()
            }
        },
        dismissButton = if (restore) done else null,
    )
}

@Composable
private fun RecoveryEventRow(
    event: HealEvent,
    snapshot: DaemonSnapshot?,
    shape: Shape,
) {
    val outcome = event.recoveryOutcome()
    val title =
        when (outcome) {
            RecoveryOutcome.KEPT -> stringResource(R.string.settings_carrier_kept)
            RecoveryOutcome.NOTHING -> stringResource(R.string.settings_restore_nothing)
            else -> eventTitle(event)
        }
    val target =
        event.subId?.let { subId ->
            snapshot?.sim(subId)?.label() ?: stringResource(R.string.settings_subscription, subId)
        }
    Surface(color = XsimTheme.surfaces.block, shape = shape, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 4.dp)) {
            Icon(
                painterResource(outcome.icon),
                contentDescription = null,
                modifier = Modifier.padding(top = 2.dp).size(20.dp),
                tint = outcome.tone.role.color,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                if (target != null) {
                    Text(
                        target,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val detail = event.technicalDetail
                if (detail == null) {
                    OutcomeLabel(outcome, Modifier.padding(top = 4.dp, bottom = 8.dp))
                } else {
                    TechnicalDetails(detail, header = { OutcomeLabel(outcome) })
                }
            }
        }
    }
}

@Composable
private fun OutcomeLabel(
    outcome: RecoveryOutcome,
    modifier: Modifier = Modifier,
) {
    Text(
        stringResource(outcome.label),
        modifier = modifier,
        style = MaterialTheme.typography.labelLarge,
        color = outcome.tone.role.color,
    )
}

/** Grouped rows: large outer corners, small inner ones, matching settings groups. */
private fun segmentShape(
    index: Int,
    count: Int,
): Shape {
    val large = 16.dp
    val small = 4.dp
    return RoundedCornerShape(
        topStart = if (index == 0) large else small,
        topEnd = if (index == 0) large else small,
        bottomStart = if (index == count - 1) large else small,
        bottomEnd = if (index == count - 1) large else small,
    )
}
