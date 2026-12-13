package dev.chralpha.pixelxsim.ui.setup

import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.setup.StepMark.CURRENT
import dev.chralpha.pixelxsim.ui.setup.StepMark.DONE
import dev.chralpha.pixelxsim.ui.setup.StepMark.UPCOMING
import org.junit.Assert.assertEquals
import org.junit.Test

class SetupModelTest {
    private val endpoint = ResolvedEndpoint("192.168.1.23", 37_215)

    private fun marks(
        localNetwork: Boolean = false,
        notification: Boolean = false,
        endpoint: ResolvedEndpoint? = null,
    ) = stepMarks(
        AppUiState(localNetworkGranted = localNetwork, notificationGranted = notification, endpoint = endpoint),
    ).let {
        listOf(
            it[SetupStep.PERMISSIONS],
            it[SetupStep.WIRELESS_DEBUGGING],
            it[SetupStep.PAIR],
            it[SetupStep.START],
        )
    }

    @Test
    fun freshInstallStartsAtPermissions() {
        assertEquals(listOf(CURRENT, UPCOMING, UPCOMING, UPCOMING), marks())
    }

    @Test
    fun permissionsNeedBothGrants() {
        assertEquals(listOf(CURRENT, UPCOMING, UPCOMING, UPCOMING), marks(localNetwork = true))
        assertEquals(listOf(CURRENT, UPCOMING, UPCOMING, UPCOMING), marks(notification = true))
    }

    @Test
    fun grantedPermissionsMoveOnToWirelessDebugging() {
        assertEquals(listOf(DONE, CURRENT, UPCOMING, UPCOMING), marks(localNetwork = true, notification = true))
    }

    @Test
    fun foundWirelessDebuggingMovesOnToPairing() {
        assertEquals(
            listOf(DONE, DONE, CURRENT, UPCOMING),
            marks(localNetwork = true, notification = true, endpoint = endpoint),
        )
    }

    @Test
    fun foundWirelessDebuggingIsDoneEvenWithoutNotifications() {
        assertEquals(listOf(CURRENT, DONE, UPCOMING, UPCOMING), marks(localNetwork = true, endpoint = endpoint))
    }
}
