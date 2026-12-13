package dev.chralpha.pixelxsim.ui.activity

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation3.runtime.NavBackStack
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.chralpha.pixelxsim.core.model.Observation
import dev.chralpha.pixelxsim.core.model.TimelineEntry
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import dev.chralpha.pixelxsim.ui.screenshot.NoActions
import dev.chralpha.pixelxsim.ui.shell.ActivityRoute
import dev.chralpha.pixelxsim.ui.shell.AppShell
import dev.chralpha.pixelxsim.ui.shell.LocalPlatformActions
import dev.chralpha.pixelxsim.ui.shell.OverviewRoute
import dev.chralpha.pixelxsim.ui.shell.PlatformActions
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w412dp-h915dp-notnight-xxhdpi"

/** Tall enough to show the whole page, event log included, without scrolling. */
private const val PHONE_TALL = "w412dp-h2400dp-notnight-xxhdpi"
private const val PHONE_TALL_DARK = "w412dp-h2400dp-night-xxhdpi"

/**
 * Activity states beyond the shared fixtures: whole pages, other windows, filtered and searched logs, expanded
 * details and the log export. Images land in `app/build/outputs/roborazzi/` for visual review.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = PHONE_TALL)
class ActivityScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun page() = shot("activity_page", Fixtures.healthy)

    @Test
    @Config(qualifiers = PHONE_TALL_DARK)
    fun pageDark() = shot("activity_page_dark", Fixtures.degraded)

    @Test
    @Config(qualifiers = "zh-rCN-$PHONE_TALL")
    fun pageChinese() = shot("activity_page_zh", Fixtures.degraded)

    @Test
    @Config(qualifiers = "w841dp-h1400dp-notnight-xhdpi")
    fun pageWide() = shot("activity_page_wide", Fixtures.healthy)

    @Test
    @Config(qualifiers = PHONE)
    fun legacyDaemon() = shot("activity_legacy", Fixtures.legacy)

    @Test
    fun observedWithoutPair() {
        val observation = Observation(dataSubId = 1, dataRoaming = true)
        render(Fixtures.noPair.copy(timeline = listOf(TimelineEntry(Fixtures.NOW - 5 * 3_600_000L, observation))))
        compose.onNodeWithText("No confirmed SIM pair in this period, so there is nothing to measure").assertExists()
        capture("activity_no_pair_observed")
    }

    @Test
    fun lanesDescribeTimePerState() {
        render(Fixtures.healthy)
        compose
            .onNodeWithContentDescription(
                "Backup calling: Ready now. Ready for 23 hr, 35 min and Not ready for 25 min",
            ).assertExists()
        compose
            .onNodeWithContentDescription(
                "Call path: Backup calling now. Backup calling for 14 hr and VoLTE for 10 hr",
            ).assertExists()
    }

    @Test
    fun sinceDaemonStart() {
        render(Fixtures.healthy)
        compose.onNodeWithText("All").performClick()
        compose.onNodeWithText("Ready since the daemon started 1 day, 2 hr ago").assertExists()
        // Events from before the last 24 hours are back in the log.
        compose.onNodeWithText("Turned on calling switches").assertExists()
        capture("activity_since_start")
    }

    @Test
    fun lastSixHours() {
        render(Fixtures.degraded)
        compose.onNodeWithText("6 h").performClick()
        compose.onNodeWithText("Ready in the last 6 hours").assertExists()
        compose.onNodeWithText("Updated the VPN exclusion").assertDoesNotExist()
        capture("activity_6h")
    }

    @Test
    fun failuresWithDetails() {
        render(Fixtures.healthy)
        compose.onNodeWithText("Failures").performClick()
        compose.onAllNodesWithContentDescription("Failed").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Succeeded").assertCountEquals(0)
        compose.onNodeWithText("Re-registered backup calling").performClick()
        compose.onNodeWithText("Write could not be verified", substring = true).assertExists()
        capture("activity_failures_details")
    }

    @Test
    fun searchWithoutMatches() {
        render(Fixtures.healthy)
        compose.onNode(hasSetTextAction()).performTextInput("zzz")
        compose.onNodeWithText("No matching events").assertExists()
        capture("activity_search_empty")
        compose.onNodeWithText("Clear filters").performClick()
        compose.onNodeWithText("Updated the VPN exclusion").assertExists()
    }

    @Test
    fun copiesTheWholeLog() {
        var copied: Pair<String, String>? = null
        val platform =
            PlatformActions({}, {}, {}, {}, {}, {}, {}, { label, text -> copied = label to text }, { _, _ -> })
        render(Fixtures.healthy, platform)
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Copy log").performClick()
        val (label, text) = copied!!
        assertEquals("Pixel XSIM activity log", label)
        val lines = text.lines()
        assertEquals(Fixtures.events.size, lines.size)
        // Oldest first, like a log file; the SIM label and outcome follow the title.
        assertTrue(lines.first(), lines.first().contains("Applied carrier settings · Travel eSIM · SIM 1 · Succeeded"))
        assertTrue(
            lines[5],
            lines[5].endsWith("Re-registered backup calling · Failed · 2 Write could not be verified"),
        )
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
        platform: PlatformActions = PlatformActions.NoOp,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides { Fixtures.NOW }, LocalPlatformActions provides platform) {
                XsimTheme {
                    AppShell(state, NoActions, backStack = remember { NavBackStack(OverviewRoute, ActivityRoute) })
                }
            }
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }
}
