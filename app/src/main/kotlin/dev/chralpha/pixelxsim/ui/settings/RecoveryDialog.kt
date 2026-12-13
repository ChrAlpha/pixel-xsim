package dev.chralpha.pixelxsim.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState

/** Placeholder; replaced by its unit. Rendered by the shell whenever [AppUiState.recovery] is set. */
@Composable
fun RecoveryDialog(
    state: AppUiState,
    actions: AppActions,
) {
    if (state.recovery == null) return
    AlertDialog(
        onDismissRequest = actions::dismissRecovery,
        confirmButton = { TextButton(onClick = actions::dismissRecovery) { Text(stringResource(R.string.done)) } },
    )
}
