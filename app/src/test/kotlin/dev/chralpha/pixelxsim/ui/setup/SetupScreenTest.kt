package dev.chralpha.pixelxsim.ui.setup

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import dev.chralpha.pixelxsim.ui.screenshot.NoActions
import dev.chralpha.pixelxsim.ui.shell.AppShell
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w412dp-h915dp-notnight-xxhdpi"

/** Tall enough to show the whole flow, including the other ways to start, without scrolling. */
private const val PHONE_TALL = "w412dp-h1600dp-notnight-xxhdpi"
private const val PHONE_TALL_DARK = "w412dp-h1600dp-night-xxhdpi"

/**
 * Setup states beyond the shared fixtures (discovery, progress, USB, manual pairing, Chinese, wide), and what the
 * controls send to [AppActions]. Images land in `app/build/outputs/roborazzi/` for visual review.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE)
class SetupScreenTest {
    @get:Rule val compose = createComposeRule()

    private val searching = Fixtures.setupReady.copy(endpoint = null)

    @Test
    @Config(qualifiers = PHONE_TALL)
    fun searchingForWirelessDebugging() = shot("setup_searching", searching)

    @Test
    @Config(qualifiers = PHONE_TALL)
    fun usbExpanded() {
        render(Fixtures.setupReady)
        compose.onNodeWithText("Start over USB").performClick()
        capture("setup_usb")
    }

    @Test
    @Config(qualifiers = PHONE_TALL_DARK)
    fun usbExpandedReconnectingDark() {
        render(Fixtures.setupReady.copy(pending = PendingAction.Reconnect))
        compose.onNodeWithText("Start over USB").performClick()
        capture("setup_usb_reconnecting_dark")
    }

    @Test
    fun startingShowsProgressAndHoldsTheOtherActions() {
        render(Fixtures.setupReady.copy(pending = PendingAction.StartDaemon))
        compose.onNodeWithText("Pair with code").assertIsNotEnabled()
        compose.onNodeWithText("Pair manually").assertIsNotEnabled()
        capture("setup_starting")
    }

    @Test
    @Config(qualifiers = "zh-rCN-$PHONE_TALL")
    fun chinese() = shot("setup_zh", searching)

    @Test
    @Config(qualifiers = "w841dp-h701dp-notnight-xhdpi")
    fun wide() = shot("setup_wide", Fixtures.setupReady)

    @Test
    fun manualPairDialog() {
        render(Fixtures.setupReady)
        openManualPairAndCapture("setup_manual_pair")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-night-xxhdpi")
    fun manualPairDialogDark() {
        render(Fixtures.setupReady)
        openManualPairAndCapture("setup_manual_pair_dark")
    }

    @Test
    fun startUsesTheDiscoveredEndpoint() {
        val actions = RecordingActions()
        render(Fixtures.setupReady, actions)
        compose.onNodeWithText("Start on 192.168.1.23:37215").performClick()
        assertEquals(listOf("start ResolvedEndpoint(host=192.168.1.23, port=37215)"), actions.calls)
    }

    @Test
    fun reconnectAndUsbConnectBothReconnect() {
        val actions = RecordingActions()
        render(Fixtures.setupFresh, actions)
        compose.onNodeWithText("Reconnect to a running daemon").performScrollTo().performClick()
        compose.onNodeWithText("Start over USB").performScrollTo().performClick()
        compose.onNodeWithText("I ran it, connect").performScrollTo().performClick()
        assertEquals(listOf("reconnect", "reconnect"), actions.calls)
    }

    private fun shot(
        name: String,
        state: AppUiState,
    ) {
        render(state)
        capture(name)
    }

    private fun render(
        state: AppUiState,
        actions: AppActions = NoActions,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides { Fixtures.NOW }) {
                XsimTheme { AppShell(state, actions) }
            }
        }
    }

    /**
     * Under Robolectric, a text field inside a dialog window never lets Compose report idle (a bare BasicTextField
     * in an AlertDialog reproduces it), so the dialog is driven by hand and captured without waiting for idle. The
     * form's parsing is covered by [ManualPairInputTest].
     */
    private fun openManualPairAndCapture(name: String) {
        compose.onNodeWithText("Pair manually").performClick()
        compose.mainClock.autoAdvance = false
        repeat(3) {
            compose.mainClock.advanceTimeBy(500)
            shadowOf(Looper.getMainLooper()).idle()
        }
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }
}

private class RecordingActions : AppActions by NoActions {
    val calls = mutableListOf<String>()

    override fun reconnect() {
        calls += "reconnect"
    }

    override fun startWireless(endpoint: ResolvedEndpoint) {
        calls += "start $endpoint"
    }

    override fun pairManually(
        host: String,
        port: Int,
        code: String,
        connectionEndpoint: ResolvedEndpoint?,
    ) {
        calls += "pair $host $port $code $connectionEndpoint"
    }
}
