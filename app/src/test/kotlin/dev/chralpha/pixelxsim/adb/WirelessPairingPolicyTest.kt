package dev.chralpha.pixelxsim.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessPairingPolicyTest {
    @Test
    fun channelsSeparateStatusFromAlertsAndLegacyChannel() {
        assertEquals("wireless_pairing", WirelessPairingService.LEGACY_CHANNEL_ID)
        assertEquals("wireless_pairing_status", WirelessPairingService.CHANNEL_STATUS)
        assertEquals("wireless_pairing_alert", WirelessPairingService.CHANNEL_ALERT)
        assertNotEquals(WirelessPairingService.LEGACY_CHANNEL_ID, WirelessPairingService.CHANNEL_ALERT)
        assertNotEquals(WirelessPairingService.CHANNEL_STATUS, WirelessPairingService.CHANNEL_ALERT)
    }

    @Test
    fun resultsSurviveForegroundNotificationRemoval() {
        assertEquals(41, WirelessPairingService.FOREGROUND_NOTIFICATION_ID)
        assertEquals(42, WirelessPairingService.RESULT_NOTIFICATION_ID)
        assertNotEquals(
            WirelessPairingService.FOREGROUND_NOTIFICATION_ID,
            WirelessPairingService.RESULT_NOTIFICATION_ID,
        )
    }

    @Test
    fun stripsWhitespaceWithoutHidingInvalidCodes() {
        for (raw in listOf("123456", " 123 456 ", "\t12\n34\r56 ")) {
            assertEquals("123456", WirelessPairingService.sanitizePairingCode(raw))
            assertTrue(WirelessPairingService.sanitizePairingCode(raw).matches(Regex("\\d{6}")))
        }
        for (raw in listOf("", " \n\t", "12345", "1234567", "123a56", "123-456")) {
            assertFalse(WirelessPairingService.sanitizePairingCode(raw).matches(Regex("\\d{6}")))
        }
        assertEquals("123a56", WirelessPairingService.sanitizePairingCode("123 a56"))
    }
}
