package dev.chralpha.pixelxsim.core.model

/** Backup-calling availability over a window. Durations only count time with a confirmed calling SIM. */
data class TimelineSummary(
    val fromMs: Long,
    val toMs: Long,
    val observedMs: Long,
    val readyMs: Long,
    /** Maximal not-ready runs overlapping the window. */
    val degradedEpisodes: Int,
    /** Mean length of not-ready runs that ended inside the window; null when none ended. */
    val meanRecoveryMs: Long?,
    /** Start of the most recent not-ready run overlapping the window. */
    val lastDegradedAtMs: Long?,
) {
    val availability: Double? get() = if (observedMs > 0) readyMs.toDouble() / observedMs else null
}

enum class Lane { BACKUP_CALLING, CALL_PATH, EPDG, DATA_ROAMING, VPN, AUTO_REPAIR }

enum class LaneTone { GOOD, WARNING, BAD, NEUTRAL, UNKNOWN }

data class LaneSegment(
    val startMs: Long,
    val endMs: Long,
    val tone: LaneTone,
    /** Set for [Lane.CALL_PATH]: the IMS technology carrying calls during the segment. */
    val imsTech: ImsTech? = null,
)

/**
 * Pure functions over oldest-first [TimelineEntry] lists. An entry holds until the next entry; the last
 * one holds until `toMs`. Time before the first entry is not covered.
 *
 * Lane tones:
 * - BACKUP_CALLING: ready GOOD, not ready BAD, no confirmed pair UNKNOWN.
 * - CALL_PATH: same tones as BACKUP_CALLING, with [LaneSegment.imsTech] set.
 * - EPDG: connected GOOD; disconnected BAD while the calling tech is WIFI or CROSS_SIM, otherwise NEUTRAL;
 *   unknown UNKNOWN.
 * - DATA_ROAMING: roaming WARNING, home NEUTRAL, unknown UNKNOWN.
 * - VPN: blocks iwlan BAD, otherwise NEUTRAL.
 * - AUTO_REPAIR: off NEUTRAL; on: HEALTHY GOOD, DEGRADED/RECOVERING WARNING, BLOCKED_BY_VPN BAD, IDLE NEUTRAL.
 */
object TimelineAnalysis {
    fun summarize(
        entries: List<TimelineEntry>,
        fromMs: Long,
        toMs: Long,
    ): TimelineSummary {
        var observed = 0L
        var ready = 0L
        var episodes = 0
        var recoveredTotal = 0L
        var recovered = 0
        var lastDegradedAt: Long? = null
        // Start of the current not-ready run, which may begin before the window.
        var runStart: Long? = null
        for ((start, end, observation) in spans(entries, Long.MIN_VALUE, toMs)) {
            val clippedStart = maxOf(start, fromMs)
            if (observation.callingReady != null && end > clippedStart) {
                observed += end - clippedStart
                if (observation.callingReady) ready += end - clippedStart
            }
            if (observation.callingReady == false) {
                if (runStart == null) runStart = start
                continue
            }
            val began = runStart ?: continue
            runStart = null
            // The run [began, start) overlaps the window when it ends after the window opens.
            if (start > fromMs) {
                episodes++
                lastDegradedAt = began
                if (observation.callingReady == true) {
                    recoveredTotal += start - began
                    recovered++
                }
            }
        }
        runStart?.let { began ->
            if (toMs > fromMs) {
                episodes++
                lastDegradedAt = began
            }
        }
        return TimelineSummary(
            fromMs = fromMs,
            toMs = toMs,
            observedMs = observed,
            readyMs = ready,
            degradedEpisodes = episodes,
            meanRecoveryMs = if (recovered > 0) recoveredTotal / recovered else null,
            lastDegradedAtMs = lastDegradedAt,
        )
    }

    /** Segments clipped to [fromMs, toMs]; adjacent segments with equal tone and tech are merged. */
    fun segments(
        entries: List<TimelineEntry>,
        lane: Lane,
        fromMs: Long,
        toMs: Long,
    ): List<LaneSegment> {
        val result = mutableListOf<LaneSegment>()
        spans(entries, fromMs, toMs).forEach { (start, end, observation) ->
            val tone = tone(lane, observation)
            val tech =
                if (lane == Lane.CALL_PATH &&
                    observation.callingReady != null
                ) {
                    ImsTech.fromCode(observation.callingImsTech)
                } else {
                    null
                }
            val previous = result.lastOrNull()
            if (previous != null && previous.endMs == start && previous.tone == tone && previous.imsTech == tech) {
                result[result.lastIndex] = previous.copy(endMs = end)
            } else {
                result += LaneSegment(start, end, tone, tech)
            }
        }
        return result
    }

    private fun tone(
        lane: Lane,
        observation: Observation,
    ): LaneTone =
        when (lane) {
            Lane.BACKUP_CALLING, Lane.CALL_PATH ->
                when (observation.callingReady) {
                    true -> LaneTone.GOOD
                    false -> LaneTone.BAD
                    null -> LaneTone.UNKNOWN
                }
            Lane.EPDG ->
                when (observation.epdgConnected) {
                    true -> LaneTone.GOOD
                    false ->
                        when (ImsTech.fromCode(observation.callingImsTech)) {
                            ImsTech.WIFI, ImsTech.CROSS_SIM -> LaneTone.BAD
                            else -> LaneTone.NEUTRAL
                        }
                    null -> LaneTone.UNKNOWN
                }
            Lane.DATA_ROAMING ->
                when (observation.dataRoaming) {
                    true -> LaneTone.WARNING
                    false -> LaneTone.NEUTRAL
                    null -> LaneTone.UNKNOWN
                }
            Lane.VPN -> if (observation.vpnBlocksIwlan) LaneTone.BAD else LaneTone.NEUTRAL
            Lane.AUTO_REPAIR ->
                if (!observation.automatic) {
                    LaneTone.NEUTRAL
                } else {
                    when (observation.health) {
                        WatchdogHealth.HEALTHY -> LaneTone.GOOD
                        WatchdogHealth.DEGRADED, WatchdogHealth.RECOVERING -> LaneTone.WARNING
                        WatchdogHealth.BLOCKED_BY_VPN -> LaneTone.BAD
                        WatchdogHealth.IDLE -> LaneTone.NEUTRAL
                    }
                }
        }

    private data class Span(
        val start: Long,
        val end: Long,
        val observation: Observation,
    )

    /** Each entry's interval clipped to [fromMs, toMs], skipping empty ones. */
    private fun spans(
        entries: List<TimelineEntry>,
        fromMs: Long,
        toMs: Long,
    ): List<Span> =
        entries.mapIndexedNotNull { index, entry ->
            val end = entries.getOrNull(index + 1)?.atMs ?: toMs
            val start = maxOf(entry.atMs, fromMs)
            val clippedEnd = minOf(end, toMs)
            if (clippedEnd > start) Span(start, clippedEnd, entry.observation) else null
        }
}
