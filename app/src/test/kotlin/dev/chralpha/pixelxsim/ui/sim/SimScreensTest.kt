package dev.chralpha.pixelxsim.ui.sim

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import dev.chralpha.pixelxsim.ui.screenshot.NoActions
import dev.chralpha.pixelxsim.ui.shell.Navigator
import dev.chralpha.pixelxsim.ui.shell.Tab
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drives the SIM screens through their real controls and checks what reaches the daemon and the navigator. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-notnight-xxhdpi")
class SimScreensTest {
    @get:Rule val compose = createComposeRule()

    private val actions = RecordingActions()
    private val navigator = RecordingNavigator()
    private val state = mutableStateOf(Fixtures.healthy)

    private fun text(
        id: Int,
        vararg args: Any,
    ) = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun show(content: @Composable (AppUiState) -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalClock provides { Fixtures.NOW }) { XsimTheme { content(state.value) } }
        }
    }

    private fun showSim(subId: Int) = show { SimDetailScreen(subId, it, actions, navigator) }

    private fun showConfirm() = show { ConfirmSimsScreen(it, actions, navigator) }

    @Test fun switchChangesKeepTheOtherValue() {
        showSim(2)
        compose.onNodeWithText(text(R.string.cross_sim)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.auto_data_switch)).performScrollTo().performClick()
        assertEquals(listOf("switches 2 true false", "switches 2 false true"), actions.calls)
    }

    @Test fun switchesWaitForTheRunningChange() {
        state.value = Fixtures.healthy.copy(pending = PendingAction.SimSwitches(2))
        showSim(2)
        compose.onNodeWithText(text(R.string.cross_sim)).performScrollTo().assertIsNotEnabled()
    }

    @Test fun carrierResetNeedsConfirmation() {
        showSim(2)
        compose.onNodeWithText(text(R.string.sim_reset)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.sim_reset_warning)).assertIsDisplayed()
        assertEquals(emptyList<String>(), actions.calls)
        captureScreenRoboImage("build/outputs/roborazzi/sim_reset_dialog.png")
        compose.onNodeWithText(text(R.string.sim_reset_confirm)).performClick()
        assertEquals(listOf("reset 2"), actions.calls)
    }

    @Test fun missingSimShowsEmptyState() {
        showSim(9)
        compose.onNodeWithText(text(R.string.sim_missing)).assertIsDisplayed()
    }

    @Test fun unassignedSimLeadsToConfirmation() {
        state.value = Fixtures.noPair
        showSim(2)
        compose.onNodeWithText(text(R.string.sim_use_for_calling)).performScrollTo().performClick()
        assertEquals(listOf("confirm sims"), navigator.calls)
    }

    @Test fun confirmingPairsTheSelectedSimAndGoesBack() {
        state.value = Fixtures.noPair
        showConfirm()
        compose
            .onNodeWithText(text(R.string.sim_confirm))
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals(listOf("pair 1 2"), actions.calls)
        assertEquals(emptyList<String>(), navigator.calls)

        state.value = Fixtures.healthy
        compose.waitForIdle()
        assertEquals(listOf("back"), navigator.calls)
    }

    @Test fun currentPairCannotBeConfirmedAgain() {
        showConfirm()
        compose.onNodeWithText(text(R.string.sim_confirm)).performScrollTo().assertIsNotEnabled()
    }

    @Test fun conflictingSimIsBlockedAndLinksToTheAffectedSim() {
        state.value = SimFixtures.roleConflict
        showConfirm()
        compose.onNodeWithText("Home Mobile · SIM 2").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Work · SIM 3").assertIsSelected()
        compose.onNodeWithText(text(R.string.sim_conflict_open, "Home Mobile · SIM 2")).performClick()
        compose.onNodeWithText(text(R.string.sim_confirm)).performScrollTo().performClick()
        assertEquals(listOf("sim 2"), navigator.calls)
        assertEquals(listOf("pair 1 3"), actions.calls)
    }

    @Test fun singleSimExplainsTheRequirement() {
        state.value = Fixtures.noPair.copy(snapshot = Fixtures.noPair.snapshot!!.copy(subs = listOf(Fixtures.dataSim)))
        showConfirm()
        compose.onNodeWithText(text(R.string.sim_confirm_need_two)).assertIsDisplayed()
    }
}

private class RecordingActions : AppActions by NoActions {
    val calls = mutableListOf<String>()

    override fun setSimSwitches(
        subId: Int,
        autoData: Boolean,
        crossSim: Boolean,
    ) {
        calls += "switches $subId $autoData $crossSim"
    }

    override fun resetCarrierConfig(subId: Int) {
        calls += "reset $subId"
    }

    override fun confirmPair(
        dataSubId: Int,
        callingSubId: Int,
    ) {
        calls += "pair $dataSubId $callingSubId"
    }
}

private class RecordingNavigator : Navigator {
    val calls = mutableListOf<String>()

    override fun openTab(tab: Tab) {
        calls += "tab $tab"
    }

    override fun openSim(subId: Int) {
        calls += "sim $subId"
    }

    override fun openConfirmSims() {
        calls += "confirm sims"
    }

    override fun back() {
        calls += "back"
    }
}
