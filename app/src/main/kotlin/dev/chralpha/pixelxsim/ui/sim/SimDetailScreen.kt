package dev.chralpha.pixelxsim.ui.sim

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
fun SimDetailScreen(
    subId: Int,
    state: AppUiState,
    actions: AppActions,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    XsimScreen(
        title = "SIM",
        modifier = modifier,
        onBack = navigator::back,
    ) { padding ->
        EmptyState(R.drawable.ic_info, "SIM", Modifier.padding(padding))
    }
}
