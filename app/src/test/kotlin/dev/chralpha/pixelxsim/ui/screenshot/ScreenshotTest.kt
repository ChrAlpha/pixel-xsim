package dev.chralpha.pixelxsim.ui.screenshot

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.shell.ActivityRoute
import dev.chralpha.pixelxsim.ui.shell.AppShell
import dev.chralpha.pixelxsim.ui.shell.ConfirmSimsRoute
import dev.chralpha.pixelxsim.ui.shell.OverviewRoute
import dev.chralpha.pixelxsim.ui.shell.SettingsRoute
import dev.chralpha.pixelxsim.ui.shell.SimDetailRoute
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders every destination from fixture states. Images land in `app/build/outputs/roborazzi/` for visual
 * review; they are not committed. Running the test also proves each screen composes without crashing.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ScreenshotTest {
    @Test fun setup() {
        shot("setup_fresh", Fixtures.setupFresh)
        shot("setup_ready", Fixtures.setupReady)
        shot("setup_fresh_dark", Fixtures.setupFresh, night = true)
    }

    @Test fun overview() {
        shot("overview_healthy", Fixtures.healthy)
        shot("overview_healthy_dark", Fixtures.healthy, night = true)
        shot("overview_degraded", Fixtures.degraded)
        shot("overview_no_pair", Fixtures.noPair)
        shot("overview_auto_repair_off", Fixtures.autoRepairOff)
        shot("overview_legacy", Fixtures.legacy)
        shot("overview_wide", Fixtures.healthy, qualifiers = WIDE)
    }

    @Test fun activity() {
        shot("activity_healthy", Fixtures.healthy, ActivityRoute)
        shot("activity_healthy_dark", Fixtures.healthy, ActivityRoute, night = true)
        shot("activity_empty", Fixtures.noPair, ActivityRoute)
        shot("activity_wide", Fixtures.degraded, ActivityRoute, qualifiers = WIDE)
    }

    @Test fun settings() {
        shot("settings", Fixtures.healthy, SettingsRoute)
        shot("settings_dark", Fixtures.healthy, SettingsRoute, night = true)
        shot("settings_restore_result", Fixtures.restoreResult, SettingsRoute)
        shot("settings_wide", Fixtures.healthy, SettingsRoute, qualifiers = WIDE)
    }

    @Test fun sims() {
        shot("sim_calling", Fixtures.healthy, SimDetailRoute(2))
        shot("sim_calling_degraded", Fixtures.degraded, SimDetailRoute(2))
        shot("sim_data", Fixtures.healthy, SimDetailRoute(1))
        shot("sim_data_dark", Fixtures.healthy, SimDetailRoute(1), night = true)
        shot("confirm_sims", Fixtures.noPair, ConfirmSimsRoute)
        shot("confirm_sims_dark", Fixtures.noPair, ConfirmSimsRoute, night = true)
    }

    private fun shot(
        name: String,
        state: AppUiState,
        route: NavKey? = null,
        night: Boolean = false,
        qualifiers: String = PHONE,
    ) {
        val (size, density) = qualifiers.split('|')
        RuntimeEnvironment.setQualifiers("$size-${if (night) "night" else "notnight"}-$density")
        val keys = listOfNotNull<NavKey>(OverviewRoute, route?.takeIf { it != OverviewRoute }).toTypedArray()
        captureRoboImage("build/outputs/roborazzi/$name.png") {
            CompositionLocalProvider(LocalClock provides { Fixtures.NOW }) {
                XsimTheme {
                    AppShell(state, NoActions, backStack = remember { NavBackStack(*keys) })
                }
            }
        }
    }

    companion object {
        /** `size|density`; night mode is inserted between them, as qualifier order requires. */
        const val PHONE = "w412dp-h915dp|xxhdpi"
        const val WIDE = "w841dp-h701dp|xhdpi"
    }
}

object NoActions : AppActions {
    override fun refresh() = Unit

    override fun setAutoRepair(enabled: Boolean) = Unit

    override fun fixNow() = Unit

    override fun kickIwlan() = Unit

    override fun setGoogleVpnExclusion(excluded: Boolean) = Unit

    override fun setSimSwitches(
        subId: Int,
        autoData: Boolean,
        crossSim: Boolean,
    ) = Unit

    override fun confirmPair(
        dataSubId: Int,
        callingSubId: Int,
    ) = Unit

    override fun restoreChanges() = Unit

    override fun resetCarrierConfig(subId: Int) = Unit

    override fun dismissRecovery() = Unit

    override fun prepareUninstall() = Unit

    override fun stopDaemon() = Unit

    override fun reconnect() = Unit

    override fun startWireless(endpoint: ResolvedEndpoint) = Unit

    override fun pairManually(
        host: String,
        port: Int,
        code: String,
        connectionEndpoint: ResolvedEndpoint?,
    ) = Unit

    override fun startPairingService() = Unit

    override fun dismissError() = Unit
}
