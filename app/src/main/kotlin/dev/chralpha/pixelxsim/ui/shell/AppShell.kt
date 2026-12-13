package dev.chralpha.pixelxsim.ui.shell

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.NavDisplay
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.activity.ActivityScreen
import dev.chralpha.pixelxsim.ui.components.LoadingScreen
import dev.chralpha.pixelxsim.ui.overview.OverviewScreen
import dev.chralpha.pixelxsim.ui.settings.RecoveryDialog
import dev.chralpha.pixelxsim.ui.settings.SettingsScreen
import dev.chralpha.pixelxsim.ui.setup.SetupScreen
import dev.chralpha.pixelxsim.ui.sim.ConfirmSimsScreen
import dev.chralpha.pixelxsim.ui.sim.SimDetailScreen
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.rememberHaptics

/**
 * App chrome. While no daemon is connected the activation flow replaces everything; once connected, the three
 * tabs live in an adaptive navigation suite (short bar on phones, rail when wide). Errors surface as a snackbar,
 * and every user action ends with confirm or reject haptics.
 */
@Composable
fun AppShell(
    state: AppUiState,
    actions: AppActions,
    modifier: Modifier = Modifier,
    backStack: NavBackStack<NavKey> = rememberNavBackStack(OverviewRoute),
) {
    val snackbar = remember { SnackbarHostState() }
    ActionFeedback(state, actions, snackbar)
    Box(modifier.fillMaxSize()) {
        when {
            state.initializing -> LoadingScreen()
            state.connected == null -> SetupScreen(state, actions)
            else -> MainNavigation(state, actions, backStack)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
    }
    RecoveryDialog(state, actions)
}

@Composable
private fun ActionFeedback(
    state: AppUiState,
    actions: AppActions,
    snackbar: SnackbarHostState,
) {
    val haptics = rememberHaptics()
    var previous by remember { mutableStateOf<PendingAction?>(null) }
    LaunchedEffect(state.pending) {
        if (previous != null && state.pending == null) {
            if (state.error == null) haptics.confirm() else haptics.reject()
        }
        previous = state.pending
    }
    LaunchedEffect(state.error) {
        val message = state.error ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        actions.dismissError()
    }
}

internal class BackStackNavigator(
    private val backStack: NavBackStack<NavKey>,
) : Navigator {
    override fun openTab(tab: Tab) {
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        if (backStack.firstOrNull() != OverviewRoute) {
            backStack.clear()
            backStack.add(OverviewRoute)
        }
        if (tab.route != OverviewRoute) backStack.add(tab.route)
    }

    override fun openSim(subId: Int) {
        backStack.add(SimDetailRoute(subId))
    }

    override fun openConfirmSims() {
        if (backStack.lastOrNull() != ConfirmSimsRoute) backStack.add(ConfirmSimsRoute)
    }

    override fun back() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
}

/** The tab whose page sits lowest under the current top of the stack. */
private fun NavBackStack<NavKey>.currentTab(): Tab = Tab.entries.lastOrNull { tab -> tab.route in this } ?: Tab.OVERVIEW

@Composable
private fun MainNavigation(
    state: AppUiState,
    actions: AppActions,
    backStack: NavBackStack<NavKey>,
) {
    val navigator = remember(backStack) { BackStackNavigator(backStack) }
    val current = backStack.currentTab()
    val top = backStack.lastOrNull()
    val onDetail = Tab.entries.none { it.route == top }
    val suiteType = NavigationSuiteScaffoldDefaults.navigationSuiteType(currentWindowAdaptiveInfo())
    val compact =
        suiteType == NavigationSuiteType.ShortNavigationBarCompact || suiteType == NavigationSuiteType.NavigationBar
    NavigationSuiteScaffold(
        navigationSuiteItems = {
            Tab.entries.forEach { tab ->
                item(
                    selected = tab == current,
                    onClick = { navigator.openTab(tab) },
                    icon = {
                        Icon(
                            painterResource(
                                if (tab ==
                                    current
                                ) {
                                    tab.selectedIcon
                                } else {
                                    tab.icon
                                },
                            ),
                            contentDescription = null,
                        )
                    },
                    label = { Text(stringResource(tab.label)) },
                )
            }
        },
        layoutType = if (onDetail && compact) NavigationSuiteType.None else suiteType,
        containerColor = XsimTheme.surfaces.page,
    ) {
        NavDisplay(
            backStack = backStack,
            onBack = { navigator.back() },
            transitionSpec = { fadeThrough() },
            popTransitionSpec = { fadeThrough() },
            predictivePopTransitionSpec = { fadeThrough() },
            entryProvider =
                entryProvider {
                    entry<OverviewRoute> { OverviewScreen(state, actions, navigator) }
                    entry<ActivityRoute> { ActivityScreen(state, actions, navigator) }
                    entry<SettingsRoute> { SettingsScreen(state, actions, navigator) }
                    entry<SimDetailRoute>(
                        metadata = sharedAxis(),
                    ) { key -> SimDetailScreen(key.subId, state, actions, navigator) }
                    entry<ConfirmSimsRoute>(metadata = sharedAxis()) { ConfirmSimsScreen(state, actions, navigator) }
                },
        )
    }
}

/** Material fade through, for switching between top-level pages. */
private fun AnimatedContentTransitionScope<Scene<NavKey>>.fadeThrough(): ContentTransform =
    (fadeIn(tween(210, delayMillis = 90)) + scaleIn(tween(210, delayMillis = 90), initialScale = 0.92f)) togetherWith
        fadeOut(tween(90))

/** Material shared axis X, for drilling into and back out of a detail page. */
private fun sharedAxis(): Map<String, Any> =
    NavDisplay.transitionSpec {
        (slideInHorizontally(tween(300)) { it / 4 } + fadeIn(tween(300))) togetherWith
            (slideOutHorizontally(tween(300)) { -it / 4 } + fadeOut(tween(150)))
    } +
        NavDisplay.popTransitionSpec {
            (slideInHorizontally(tween(300)) { -it / 4 } + fadeIn(tween(300))) togetherWith
                (slideOutHorizontally(tween(300)) { it / 4 } + fadeOut(tween(150)))
        } +
        NavDisplay.predictivePopTransitionSpec {
            (slideInHorizontally(tween(300)) { -it / 4 } + fadeIn(tween(300))) togetherWith
                (slideOutHorizontally(tween(300)) { it / 4 } + fadeOut(tween(150)))
        }
