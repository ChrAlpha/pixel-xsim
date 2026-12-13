package dev.chralpha.pixelxsim.status

import android.content.Intent
import dev.chralpha.pixelxsim.ipc.DaemonConnectionState
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LaunchShortcutsTest {
    @Test fun shortcutsAreRecognisedByAction() {
        assertEquals(LaunchShortcut.REPAIR, LaunchShortcut.of(Intent("dev.chralpha.pixelxsim.action.REPAIR")))
        assertEquals(LaunchShortcut.ACTIVITY, LaunchShortcut.of(Intent("dev.chralpha.pixelxsim.action.ACTIVITY")))
        assertEquals(null, LaunchShortcut.of(Intent(Intent.ACTION_MAIN)))
        assertEquals(null, LaunchShortcut.of(null))
    }

    @Test fun repairWaitsForTheFirstConnectionAndRead() {
        assertEquals(RepairLaunch.WAIT, repairLaunch(Fixtures.setupFresh.copy(initializing = true)))
        assertEquals(
            RepairLaunch.WAIT,
            repairLaunch(Fixtures.setupFresh.copy(connection = DaemonConnectionState.Connecting)),
        )
        assertEquals(RepairLaunch.WAIT, repairLaunch(Fixtures.healthy.copy(snapshot = null)))
        assertEquals(RepairLaunch.WAIT, repairLaunch(Fixtures.healthy.copy(pending = PendingAction.Restore)))
    }

    @Test fun repairRunsOnlyWithAUsableDaemonAndAConfirmedPair() {
        assertEquals(RepairLaunch.RUN, repairLaunch(Fixtures.healthy))
        assertEquals(RepairLaunch.RUN, repairLaunch(Fixtures.autoRepairOff))
        assertEquals(RepairLaunch.DROP, repairLaunch(Fixtures.noPair))
        assertEquals(RepairLaunch.DROP, repairLaunch(Fixtures.legacy))
        assertEquals(RepairLaunch.DROP, repairLaunch(Fixtures.healthy.copy(appVersionCode = 3)))
        assertEquals(RepairLaunch.DROP, repairLaunch(Fixtures.setupFresh))
    }
}
