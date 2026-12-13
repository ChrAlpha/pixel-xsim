package dev.chralpha.pixelxsim.ui.sim

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import dev.chralpha.pixelxsim.ui.screenshot.NoActions
import dev.chralpha.pixelxsim.ui.screenshot.ScreenshotTest
import dev.chralpha.pixelxsim.ui.shell.AppShell
import dev.chralpha.pixelxsim.ui.shell.ConfirmSimsRoute
import dev.chralpha.pixelxsim.ui.shell.OverviewRoute
import dev.chralpha.pixelxsim.ui.shell.SimDetailRoute
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** SIM states the shared [ScreenshotTest] does not cover: conflicts, unassigned SIMs, progress, wide and full pages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SimScreenshotTest {
    @Test fun confirmSims() {
        shot("confirm_sims_conflict", SimFixtures.roleConflict, ConfirmSimsRoute)
        shot("confirm_sims_conflict_dark", SimFixtures.roleConflict, ConfirmSimsRoute, night = true)
        shot("confirm_sims_wide", Fixtures.noPair, ConfirmSimsRoute, qualifiers = ScreenshotTest.WIDE)
    }

    @Test fun simDetail() {
        shot("sim_calling_full", Fixtures.degraded, SimDetailRoute(2), qualifiers = TALL)
        shot("sim_unassigned_full", SimFixtures.roleConflict, SimDetailRoute(3), qualifiers = TALL)
        shot(
            "sim_calling_busy",
            Fixtures.healthy.copy(pending = PendingAction.SimSwitches(2)),
            SimDetailRoute(2),
            qualifiers = TALL,
        )
        shot("sim_wide", Fixtures.healthy, SimDetailRoute(2), qualifiers = ScreenshotTest.WIDE)
        shot("sim_missing", Fixtures.healthy, SimDetailRoute(9))
    }

    private fun shot(
        name: String,
        state: AppUiState,
        route: NavKey,
        night: Boolean = false,
        qualifiers: String = ScreenshotTest.PHONE,
    ) {
        val (size, density) = qualifiers.split('|')
        RuntimeEnvironment.setQualifiers("$size-${if (night) "night" else "notnight"}-$density")
        captureRoboImage("build/outputs/roborazzi/$name.png") {
            CompositionLocalProvider(LocalClock provides { Fixtures.NOW }) {
                XsimTheme {
                    AppShell(state, NoActions, backStack = remember { NavBackStack(OverviewRoute, route) })
                }
            }
        }
    }

    private companion object {
        /** A phone tall enough to show a whole SIM page at once. */
        const val TALL = "w412dp-h1500dp|xxhdpi"
    }
}
