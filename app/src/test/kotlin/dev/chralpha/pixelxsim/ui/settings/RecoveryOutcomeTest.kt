package dev.chralpha.pixelxsim.ui.settings

import dev.chralpha.pixelxsim.core.model.HealEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryOutcomeTest {
    @Test
    fun `restore steps report their own result`() {
        assertEquals(
            RecoveryOutcome.DONE,
            HealEvent(0, "restore_AUTO_DATA", 2, "Already at original value (true)").recoveryOutcome(),
        )
        assertEquals(
            RecoveryOutcome.FAILED,
            HealEvent(0, "restore_CROSS_SIM", 2, ok = false, error = "Skipped an unverified change").recoveryOutcome(),
        )
    }

    @Test
    fun `restore with nothing recorded is not a success`() {
        assertEquals(
            RecoveryOutcome.NOTHING,
            HealEvent(0, "restore", detail = "No recorded switch or VPN changes. Earlier values are unknown.")
                .recoveryOutcome(),
        )
    }

    @Test
    fun `carrier settings left by restore need their own reset`() {
        assertEquals(
            RecoveryOutcome.KEPT,
            HealEvent(0, "carrier_config", 1, "Separate reset required for data overrides", ok = false)
                .recoveryOutcome(),
        )
    }

    @Test
    fun `carrier reset reports success or failure`() {
        assertEquals(RecoveryOutcome.DONE, HealEvent(0, "reset_carrier", 1, "Reset requested.").recoveryOutcome())
        assertEquals(
            RecoveryOutcome.FAILED,
            HealEvent(0, "reset_carrier", 1, ok = false, error = "Readback unavailable").recoveryOutcome(),
        )
    }
}
