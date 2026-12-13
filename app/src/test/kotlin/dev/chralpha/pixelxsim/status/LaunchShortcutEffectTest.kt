package dev.chralpha.pixelxsim.status

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import dev.chralpha.pixelxsim.ui.screenshot.NoActions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LaunchShortcutEffectTest {
    @get:Rule val compose = createEmptyComposeRule()

    private var repairs = 0
    private var activityTabs = 0
    private var state by mutableStateOf(Fixtures.healthy.copy(initializing = true, snapshot = null))

    private val actions =
        object : AppActions by NoActions {
            override fun fixNow() {
                repairs++
            }
        }

    private fun launch(shortcut: LaunchShortcut?): ActivityController<ComponentActivity> {
        val intent = Intent(shortcut?.action ?: Intent.ACTION_MAIN)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java, intent).setup()
        controller.get().setContent { LaunchShortcutEffect(controller.get(), state, actions) { activityTabs++ } }
        compose.waitForIdle()
        return controller
    }

    private fun settle(next: AppUiState) {
        state = next
        compose.waitForIdle()
    }

    @Test fun repairRunsOnceWhenTheDaemonBecomesUsable() {
        launch(LaunchShortcut.REPAIR)
        assertEquals(0, repairs)
        settle(Fixtures.healthy.copy(snapshot = null))
        assertEquals(0, repairs)
        settle(Fixtures.healthy)
        assertEquals(1, repairs)
        settle(Fixtures.healthy.copy(events = emptyList()))
        assertEquals(1, repairs)
    }

    @Test fun repairWithoutAConfirmedPairOnlyOpensTheApp() {
        launch(LaunchShortcut.REPAIR)
        settle(Fixtures.noPair)
        settle(Fixtures.healthy)
        assertEquals(0, repairs)
    }

    @Test fun newIntentsAreRoutedToo() {
        val controller = launch(null)
        settle(Fixtures.healthy)
        assertEquals(0, repairs + activityTabs)
        controller.newIntent(Intent(LaunchShortcut.ACTIVITY.action))
        compose.waitForIdle()
        assertEquals(1, activityTabs)
        controller.newIntent(Intent(LaunchShortcut.REPAIR.action))
        compose.waitForIdle()
        assertEquals(1, repairs)
        assertEquals(1, activityTabs)
    }
}
