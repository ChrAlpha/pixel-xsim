package dev.chralpha.pixelxsim.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavBackStack
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.RecoveryResult
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import dev.chralpha.pixelxsim.ui.screenshot.NoActions
import dev.chralpha.pixelxsim.ui.shell.AppShell
import dev.chralpha.pixelxsim.ui.shell.OverviewRoute
import dev.chralpha.pixelxsim.ui.shell.SettingsRoute
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w412dp-h915dp-notnight-xxhdpi"
private const val PHONE_DARK = "w412dp-h915dp-night-xxhdpi"

/** Tall enough to show the whole page without scrolling. */
private const val PHONE_TALL = "w412dp-h2400dp-notnight-xxhdpi"
private const val PHONE_TALL_DARK = "w412dp-h2400dp-night-xxhdpi"

/**
 * Settings states beyond the shared fixtures: whole pages (tall viewports), dialogs reached by a tap, and recovery
 * results. Images land in `app/build/outputs/roborazzi/` for visual review.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class SettingsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(qualifiers = PHONE_TALL)
    fun page() = shot("settings_page", Fixtures.healthy)

    @Test
    @Config(qualifiers = PHONE_TALL_DARK)
    fun pageDark() = shot("settings_page_dark", Fixtures.degraded.withVpnError())

    @Test
    @Config(qualifiers = PHONE_TALL)
    fun pageDegraded() = shot("settings_page_degraded", Fixtures.degraded.withVpnError())

    @Test
    @Config(qualifiers = PHONE_TALL)
    fun pageNoPair() = shot("settings_page_no_pair", Fixtures.noPair)

    @Test
    @Config(qualifiers = PHONE_TALL)
    fun pageLegacy() = shot("settings_page_legacy", Fixtures.legacy)

    @Test
    @Config(qualifiers = PHONE_TALL)
    fun pageBusy() = shot("settings_page_busy", Fixtures.healthy.copy(pending = PendingAction.FixNow))

    @Test
    @Config(qualifiers = "zh-rCN-$PHONE_TALL")
    fun pageChinese() = shot("settings_page_zh", Fixtures.degraded.withVpnError())

    @Test
    @Config(qualifiers = "w841dp-h1400dp-notnight-xhdpi")
    fun pageWide() = shot("settings_page_wide", Fixtures.healthy)

    @Test
    fun stopConfirmation() {
        render(Fixtures.healthy)
        compose.onNodeWithText("Stop daemon").performClick()
        capture("settings_stop_confirm")
    }

    @Test
    fun resetResults() {
        render(
            Fixtures.healthy.copy(
                recovery =
                    RecoveryResult(
                        2,
                        listOf(
                            HealEvent(
                                Fixtures.NOW,
                                "reset_carrier",
                                2,
                                ok = false,
                                error = "Readback unavailable",
                            ),
                        ),
                    ),
            ),
        )
        compose.onNodeWithText("Details").performClick()
        capture("settings_reset_result")
    }

    @Test
    @Config(qualifiers = PHONE_DARK)
    fun restoreResultsReadyToUninstall() =
        shot(
            "settings_restore_result_ready_dark",
            Fixtures.autoRepairOff.copy(
                recovery =
                    RecoveryResult(
                        null,
                        listOf(
                            HealEvent(Fixtures.NOW, "restore", detail = "No recorded switch or VPN changes."),
                            HealEvent(
                                Fixtures.NOW,
                                "carrier_config",
                                1,
                                "Separate reset required for data overrides",
                                ok = false,
                            ),
                        ),
                    ),
            ),
        )

    @Test
    fun restoreResultsUninstalling() {
        render(
            Fixtures.autoRepairOff.copy(
                pending = PendingAction.Uninstall,
                recovery = Fixtures.restoreResult.recovery,
            ),
        )
        compose.onAllNodesWithText("Details")[2].performClick()
        capture("settings_restore_result_uninstalling")
    }

    private fun shot(
        name: String,
        state: AppUiState,
    ) {
        render(state)
        capture(name)
    }

    private fun render(state: AppUiState) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides { Fixtures.NOW }) {
                XsimTheme {
                    AppShell(state, NoActions, backStack = remember { NavBackStack(OverviewRoute, SettingsRoute) })
                }
            }
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun AppUiState.withVpnError() =
        copy(snapshot = snapshot?.copy(vpnExclusionError = "dumpsys vpn_management: Permission Denial"))
}
