package dev.chralpha.pixelxsim.ui.overview

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.VpnNetworkInfo
import dev.chralpha.pixelxsim.ui.ProblemReason
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class OverviewModelTest {
    private val snapshot = Fixtures.healthy.snapshot!!

    private fun withCalling(transform: SimStatus.() -> SimStatus) =
        snapshot.copy(subs = listOf(Fixtures.dataSim, Fixtures.callingSim.transform()))

    @Test fun verdictFollowsDaemonPairAndProblems() {
        assertEquals(Verdict.READY, Fixtures.healthy.verdict())
        assertEquals(Verdict.ATTENTION, Fixtures.degraded.verdict())
        assertEquals(Verdict.NO_PAIR, Fixtures.noPair.verdict())
        assertEquals(Verdict.OUTDATED, Fixtures.legacy.verdict())
        assertEquals(Verdict.OUTDATED, Fixtures.healthy.copy(appVersionCode = 3).verdict())
        assertNull(Fixtures.healthy.copy(snapshot = null).verdict())
    }

    @Test fun backupCallingRunsThroughDataSimAndTunnel() {
        val path = callPath(snapshot)!!
        assertEquals(listOf(Hop.CALLING_SIM, Hop.DATA_SIM, Hop.TUNNEL, Hop.CARRIER), path.nodes.map { it.hop })
        assertEquals(listOf(Tone.NEUTRAL, Tone.GOOD, Tone.GOOD, Tone.GOOD), path.nodes.map { it.tone })
        assertEquals(listOf(2, 1, null, null), path.nodes.map { it.subId })
        assertNull(path.broken)
    }

    @Test fun firstFailingHopIsTheRootCause() {
        val path = callPath(Fixtures.degraded.snapshot!!)!!
        assertEquals(
            listOf(Hop.CALLING_SIM, Hop.DATA_SIM, Hop.VPN, Hop.TUNNEL, Hop.CARRIER),
            path.nodes.map { it.hop },
        )
        assertEquals(listOf(Tone.NEUTRAL, Tone.GOOD, Tone.BAD, Tone.BAD, Tone.BAD), path.nodes.map { it.tone })
        assertEquals(ProblemReason.ThirdPartyVpnBlocksIwlan("com.example.vpn"), path.broken?.failure)
    }

    @Test fun googleVpnGateNamesGoogle() {
        val path =
            callPath(
                snapshot.copy(
                    vpns =
                        listOf(
                            VpnNetworkInfo(1, "com.example.vpn", coversUid1000 = true),
                            VpnNetworkInfo(2, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, coversUid1000 = true),
                        ),
                ),
            )!!
        assertEquals(ProblemReason.VpnByGoogleBlocksIwlan, path.broken?.failure)
    }

    @Test fun wifiCallingRunsThroughWifi() {
        val path = callPath(withCalling { copy(imsTechCode = ImsTech.WIFI.code) })!!
        assertEquals(listOf(Hop.CALLING_SIM, Hop.WIFI, Hop.TUNNEL, Hop.CARRIER), path.nodes.map { it.hop })
    }

    @Test fun nativeCellularSkipsTunnelAndVpn() {
        val path =
            callPath(
                withCalling { copy(imsTechCode = ImsTech.LTE.code, iwlan = null) }
                    .copy(vpns = listOf(VpnNetworkInfo(1, "com.example.vpn", coversUid1000 = true))),
            )!!
        assertEquals(listOf(Hop.CALLING_SIM, Hop.MOBILE_NETWORK, Hop.CARRIER), path.nodes.map { it.hop })
        assertEquals(listOf(Tone.NEUTRAL, Tone.GOOD, Tone.GOOD), path.nodes.map { it.tone })
        assertEquals(false, path.tunnelled)
    }

    @Test fun unregisteredShowsTheExpectedBackupPath() {
        val path =
            callPath(
                withCalling {
                    copy(
                        imsRegistered = false,
                        imsTechCode = ImsTech.UNKNOWN.code,
                        iwlan = IwlanSubState(2, networkConnected = false, epdgConnected = false),
                    )
                },
            )!!
        assertEquals(listOf(Hop.CALLING_SIM, Hop.DATA_SIM, Hop.TUNNEL, Hop.CARRIER), path.nodes.map { it.hop })
        assertEquals(ProblemReason.IwlanNetworkDown, path.broken?.failure)
        assertEquals(ProblemReason.ImsNotRegistered, path.nodes.last().failure)
    }

    @Test fun unknownStatesStayNeutral() {
        val path = callPath(withCalling { copy(imsRegistered = null, iwlan = null) })!!
        assertEquals(listOf(Tone.NEUTRAL, Tone.NEUTRAL, Tone.NEUTRAL, Tone.NEUTRAL), path.nodes.map { it.tone })
        assertNull(path.broken)
    }

    @Test fun noPathWithoutConfirmedCallingSim() {
        assertNull(callPath(Fixtures.noPair.snapshot!!))
        assertNull(callPath(snapshot.copy(subs = listOf(Fixtures.dataSim))))
    }

    @Test fun deregisteredSimNoLongerClaimsItsLastTechnology() {
        assertEquals(ImsTech.CROSS_SIM, Fixtures.callingSim.callTech())
        assertEquals(ImsTech.UNKNOWN, Fixtures.callingSim.copy(imsRegistered = false).callTech())
        assertEquals(ImsTech.CROSS_SIM, Fixtures.callingSim.copy(imsRegistered = null).callTech())
    }

    @Test fun lastRepairIgnoresFailuresAndNonRepairs() {
        val events =
            listOf(
                HealEvent(1, "kick_cross_sim"),
                HealEvent(2, "carrier_config", 1),
                HealEvent(3, "kick_cross_sim", ok = false),
                HealEvent(4, "set_switches", 2),
                HealEvent(5, "restore"),
            )
        assertEquals(2L, lastRepair(events)?.timestampMs)
        assertNull(lastRepair(listOf(HealEvent(1, "restore_AUTO_DATA"))))
    }

    @Test fun recentEventsAreNewestFirst() {
        val events = (1L..5L).map { HealEvent(it, "kick_cross_sim") }
        assertEquals(listOf(5L, 4L, 3L), recentEvents(events).map { it.timestampMs })
        assertEquals(listOf(1L), recentEvents(events.take(1)).map { it.timestampMs })
    }

    @Test fun availabilityWindowStartsAtDaemonStartWithinADay() {
        val now = Fixtures.NOW
        assertEquals(now - DAY_MS, availabilityFrom(snapshot, now))
        val young = snapshot.copy(daemonStartTimeMs = now - 3_600_000)
        assertEquals(now - 3_600_000, availabilityFrom(young, now))
    }

    @Test fun availabilityRoundsDown() {
        assertEquals("99.9%", formatAvailability(0.99999, Locale.US))
        assertEquals("100%", formatAvailability(1.0, Locale.US))
        assertEquals("98.2%", formatAvailability(0.98263, Locale.US))
        assertEquals("0%", formatAvailability(0.0, Locale.US))
    }
}
