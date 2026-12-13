package dev.chralpha.pixelxsim.ui.setup

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.components.EmptyState
import dev.chralpha.pixelxsim.ui.components.XsimScreen

/** Placeholder; replaced by its unit. Shown instead of the tabs while no daemon is connected. */
@Composable
fun SetupScreen(
    state: AppUiState,
    actions: AppActions,
    modifier: Modifier = Modifier,
) {
    XsimScreen(title = "Set up", modifier = modifier) { padding ->
        EmptyState(R.drawable.ic_info, "Set up", Modifier.padding(padding))
    }
}
