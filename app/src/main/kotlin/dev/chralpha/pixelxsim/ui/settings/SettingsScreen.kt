package dev.chralpha.pixelxsim.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.components.EmptyState
import dev.chralpha.pixelxsim.ui.components.StatusPill
import dev.chralpha.pixelxsim.ui.components.XsimScreen
import dev.chralpha.pixelxsim.ui.shell.Navigator

/** Placeholder; replaced by its unit. */
@Composable
fun SettingsScreen(
    state: AppUiState,
    actions: AppActions,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    XsimScreen(
        title = "Settings",
        modifier = modifier,
        actions = { StatusPill(state, actions::fixNow, navigator::openConfirmSims) },
    ) { padding ->
        EmptyState(R.drawable.ic_info, "Settings", Modifier.padding(padding))
    }
}
