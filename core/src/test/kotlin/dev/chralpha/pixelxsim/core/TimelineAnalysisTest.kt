package dev.chralpha.pixelxsim.core

import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.Lane
import dev.chralpha.pixelxsim.core.model.LaneSegment
import dev.chralpha.pixelxsim.core.model.LaneTone
import dev.chralpha.pixelxsim.core.model.Observation
import dev.chralpha.pixelxsim.core.model.TimelineAnalysis
import dev.chralpha.pixelxsim.core.model.TimelineEntry
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineAnalysisTest {
    private fun at(
        ms: Long,
        ready: Boolean?,
        tech: ImsTech = ImsTech.CROSS_SIM,
        epdg: Boolean? = ready,
        roaming: Boolean? = true,
        vpn: Boolean = false,
        automatic: Boolean = true,
        health: WatchdogHealth = WatchdogHealth.HEALTHY,
    ) = TimelineEntry(
        ms,
        Observation(
            dataSubId = 1,
            callingSubId = if (ready == null) null else 2,
            callingReady = ready,
            callingImsTech = tech.code,
            epdgConnected = epdg,
            dataRoaming = roaming,
            vpnBlocksIwlan = vpn,
            health = health,
            automatic = automatic,
        ),
    )

    @Test
    fun emptyTimelineHasNoAvailability() {
        val summary = TimelineAnalysis.summarize(emptyList(), 0, 100)
        assertEquals(0, summary.observedMs)
        assertNull(summary.availability)
        assertEquals(0, summary.degradedEpisodes)
        assertNull(summary.meanRecoveryMs)
        assertNull(summary.lastDegradedAtMs)
    }

    @Test
    fun availabilityCountsOnlyTimeWithAConfirmedPair() {
        val entries = listOf(at(0, null), at(100, true), at(300, false), at(400, true))
        val summary = TimelineAnalysis.summarize(entries, 0, 500)
        assertEquals(400, summary.observedMs)
        assertEquals(300, summary.readyMs)
        assertEquals(0.75, summary.availability!!, 1e-9)
        assertEquals(1, summary.degradedEpisodes)
        assertEquals(100L, summary.meanRecoveryMs)
        assertEquals(300L, summary.lastDegradedAtMs)
    }

    @Test
    fun runStartingBeforeTheWindowKeepsItsFullRecoveryTime() {
        val entries =
            listOf(at(0, true), at(50, false), at(80, false, health = WatchdogHealth.RECOVERING), at(150, true))
        val summary = TimelineAnalysis.summarize(entries, 100, 200)
        assertEquals(100, summary.observedMs)
        assertEquals(50, summary.readyMs)
        assertEquals(1, summary.degradedEpisodes)
        assertEquals(100L, summary.meanRecoveryMs)
        assertEquals(50L, summary.lastDegradedAtMs)
    }

    @Test
    fun runThatEndedBeforeTheWindowIsIgnored() {
        val entries = listOf(at(0, false), at(40, true))
        val summary = TimelineAnalysis.summarize(entries, 50, 100)
        assertEquals(0, summary.degradedEpisodes)
        assertNull(summary.meanRecoveryMs)
        assertEquals(1.0, summary.availability!!, 1e-9)
    }

    @Test
    fun openRunCountsAsAnEpisodeWithoutRecovery() {
        val entries = listOf(at(0, true), at(60, false))
        val summary = TimelineAnalysis.summarize(entries, 0, 100)
        assertEquals(1, summary.degradedEpisodes)
        assertNull(summary.meanRecoveryMs)
        assertEquals(60L, summary.lastDegradedAtMs)
    }

    @Test
    fun runEndedByUnconfirmingThePairIsAnEpisodeButNotARecovery() {
        val entries = listOf(at(0, false), at(30, null), at(60, true), at(70, false), at(90, true))
        val summary = TimelineAnalysis.summarize(entries, 0, 100)
        assertEquals(2, summary.degradedEpisodes)
        assertEquals(20L, summary.meanRecoveryMs)
        assertEquals(70L, summary.lastDegradedAtMs)
        assertEquals(70, summary.observedMs)
    }

    @Test
    fun segmentsMergeEqualTonesAndClipToTheWindow() {
        val entries =
            listOf(
                at(0, true, ImsTech.LTE, epdg = null),
                at(10, true, ImsTech.LTE, epdg = null, health = WatchdogHealth.DEGRADED),
                at(20, false),
                at(30, true),
            )
        assertEquals(
            listOf(
                LaneSegment(5, 20, LaneTone.GOOD),
                LaneSegment(20, 30, LaneTone.BAD),
                LaneSegment(30, 40, LaneTone.GOOD),
            ),
            TimelineAnalysis.segments(entries, Lane.BACKUP_CALLING, 5, 40),
        )
        assertEquals(
            listOf(
                LaneSegment(5, 20, LaneTone.GOOD, ImsTech.LTE),
                LaneSegment(20, 30, LaneTone.BAD, ImsTech.CROSS_SIM),
                LaneSegment(30, 40, LaneTone.GOOD, ImsTech.CROSS_SIM),
            ),
            TimelineAnalysis.segments(entries, Lane.CALL_PATH, 5, 40),
        )
        assertEquals(
            listOf(
                LaneSegment(5, 10, LaneTone.GOOD),
                LaneSegment(10, 20, LaneTone.WARNING),
                LaneSegment(20, 40, LaneTone.GOOD),
            ),
            TimelineAnalysis.segments(entries, Lane.AUTO_REPAIR, 5, 40),
        )
    }

    @Test
    fun laneTonesFollowTheDocumentedMapping() {
        val entries =
            listOf(
                at(0, false, ImsTech.LTE, epdg = false, roaming = false),
                at(10, false, ImsTech.WIFI, epdg = false, roaming = null, vpn = true, automatic = false),
                at(20, null, ImsTech.UNKNOWN, epdg = null, health = WatchdogHealth.BLOCKED_BY_VPN),
            )

        fun tones(lane: Lane) = TimelineAnalysis.segments(entries, lane, 0, 30).map { it.tone }
        assertEquals(listOf(LaneTone.NEUTRAL, LaneTone.BAD, LaneTone.UNKNOWN), tones(Lane.EPDG))
        assertEquals(listOf(LaneTone.NEUTRAL, LaneTone.UNKNOWN, LaneTone.WARNING), tones(Lane.DATA_ROAMING))
        assertEquals(listOf(LaneTone.NEUTRAL, LaneTone.BAD, LaneTone.NEUTRAL), tones(Lane.VPN))
        assertEquals(listOf(LaneTone.GOOD, LaneTone.NEUTRAL, LaneTone.BAD), tones(Lane.AUTO_REPAIR))
        assertEquals(listOf(LaneTone.BAD, LaneTone.UNKNOWN), tones(Lane.BACKUP_CALLING))
        assertNull(TimelineAnalysis.segments(entries, Lane.CALL_PATH, 0, 30).last().imsTech)
    }
}
