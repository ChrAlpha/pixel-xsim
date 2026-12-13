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
        confirmedCallingSubId = calling.subId,
        vpns = vpns,
        vpnByGoogleExcludesIwlan = googleExcluded,
    )

    @Test
    fun diagnosticsOnlyUseConfirmedCallingSim() {
        val pair = snapshot()
        val extra = SimStatus(3, 2, "Other", false, crossSimEnabled = false)
        val three = pair.copy(subs = listOf(extra) + pair.subs)
        val report = DiagnosticsSummary.evaluate(three)
        assertTrue(report.healthy)
        assertEquals("Calling", report.callingSimName)
        assertEquals(null, DiagnosticsSummary.evaluate(three.copy(confirmedCallingSubId = null)).callingSimName)
    }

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

    @Test
    fun googleVpnStillWarnsAfterExclusionUntilUidCoverageClears() {
        val google = VpnNetworkInfo(1000, "com.google.android.apps.privacy.wildlife", true)
        val blocked = DiagnosticsSummary.evaluate(snapshot(vpns = listOf(google), googleExcluded = true))
        assertFalse(blocked.healthy)
        assertEquals(listOf(ProblemReason.VpnByGoogleBlocksIwlan), blocked.problems)
        val cleared = DiagnosticsSummary.evaluate(snapshot(vpns = listOf(google.copy(coversUid1000 = false))))
        assertTrue(cleared.healthy)
        assertTrue(cleared.problems.isEmpty())
    }

    @Test fun cellularImsAndWifiWithoutIwlanDumpStayHealthy() {
        for (tech in listOf(0, 3, 4)) {
            val sim = snapshot().subs.last().copy(imsTechCode = tech, iwlan = IwlanSubState(2, false, false))
            assertTrue(DiagnosticsSummary.evaluate(snapshot(calling = sim)).healthy)
        }
        for (tech in listOf(1, 2)) {
            val sim = snapshot().subs.last().copy(imsTechCode = tech, iwlan = null)
            assertTrue(DiagnosticsSummary.evaluate(snapshot(calling = sim)).healthy)
        }
        val unknown = snapshot().subs.last().copy(imsTechCode = -1, iwlan = null)
        assertTrue(ProblemReason.ImsNotRegistered in DiagnosticsSummary.evaluate(snapshot(calling = unknown)).problems)
        assertFalse(ProblemReason.EpdgTunnelDown in DiagnosticsSummary.evaluate(snapshot(calling = unknown)).problems)
    }
}
