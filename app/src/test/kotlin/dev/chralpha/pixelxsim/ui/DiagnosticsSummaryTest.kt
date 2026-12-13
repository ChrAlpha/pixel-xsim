package dev.chralpha.pixelxsim.ui

import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.VpnNetworkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsSummaryTest {
    private fun snapshot(
        calling: SimStatus =
            SimStatus(
                subId = 2,
                slotIndex = 1,
                displayName = "Calling",
                isDefaultData = false,
                autoDataSwitchEnabled = true,
                crossSimEnabled = true,
                imsRegistered = true,
                imsTechCode = 2,
                iwlan = IwlanSubState(2, true, true),
            ),
        data: SimStatus =
            SimStatus(
                subId = 1,
                slotIndex = 0,
                displayName = "Data",
                isDefaultData = true,
                forceHomeNetwork = true,
            ),
        vpns: List<VpnNetworkInfo> = emptyList(),
        googleExcluded: Boolean? = true,
    ) = DaemonSnapshot(
        0,
        1,
        1,
        2000,
        0,
        true,
        1,
        subs = listOf(data, calling),
        vpns = vpns,
        vpnByGoogleExcludesIwlan = googleExcluded,
    )

    @Test
    fun healthyCrossSimAndWifiHaveNoProblems() {
        assertTrue(DiagnosticsSummary.evaluate(snapshot()).healthy)
        val wifi = snapshot(calling = snapshot().subs.last().copy(imsTechCode = 1))
        assertTrue(DiagnosticsSummary.evaluate(wifi).healthy)
    }

    @Test
    fun reportsDataConfigAndCallingSwitchProblems() {
        val summary =
            DiagnosticsSummary.evaluate(
                snapshot(
                    data = snapshot().subs.first().copy(forceHomeNetwork = false),
                    calling = snapshot().subs.last().copy(autoDataSwitchEnabled = false, crossSimEnabled = false),
                ),
            )
        assertTrue(ProblemReason.MissingDataForceHome in summary.problems)
        assertTrue(ProblemReason.AutoDataSwitchOff in summary.problems)
        assertTrue(ProblemReason.CrossSimOff in summary.problems)
    }

    @Test
    fun distinguishesGoogleAndThirdPartyVpnAndReportsEpdg() {
        val google = VpnNetworkInfo(1000, "com.google.android.apps.privacy.wildlife", true)
        val thirdParty = VpnNetworkInfo(12345, "example.vpn", true)
        val vpnProblems =
            DiagnosticsSummary
                .evaluate(
                    snapshot(vpns = listOf(google, thirdParty), googleExcluded = false),
                ).problems
        assertTrue(ProblemReason.VpnByGoogleBlocksIwlan in vpnProblems)
        assertTrue(ProblemReason.ThirdPartyVpnBlocksIwlan("example.vpn") in vpnProblems)
        val epdg =
            DiagnosticsSummary.evaluate(
                snapshot(calling = snapshot().subs.last().copy(iwlan = IwlanSubState(2, true, false))),
            )
        assertFalse(epdg.healthy)
        assertEquals(1, epdg.problems.count { it == ProblemReason.EpdgTunnelDown })
    }
}
