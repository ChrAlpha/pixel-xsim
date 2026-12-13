package dev.chralpha.pixelxsim.ui.activity

import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.LaneSegment
import dev.chralpha.pixelxsim.ui.technicalDetail
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MINUTES = 24 * 60L

/** The period the page covers. Every window is clipped to the daemon's lifetime, which bounds the timeline. */
enum class ActivityWindow(
    private val durationMs: Long?,
) {
    SIX_HOURS(6 * HOUR_MS),
    DAY(24 * HOUR_MS),
    SINCE_START(null),
    ;

    fun startMs(
        nowMs: Long,
        daemonStartMs: Long,
    ): Long = durationMs?.let { maxOf(nowMs - it, daemonStartMs) } ?: daemonStartMs
}

enum class EventCategory { REPAIR, USER_ACTION, OTHER }

private val RepairOps = setOf("carrier_config", "enable_switches", "kick_cross_sim", "vpn_exclusion", "watchdog")
private val UserActionOps = setOf("set_switches", "reset_carrier")

/** What caused a daemon event: its own repair, or a change the user asked for. */
fun eventCategory(op: String): EventCategory =
    when {
        op in RepairOps -> EventCategory.REPAIR
        op in UserActionOps || op.startsWith("restore") -> EventCategory.USER_ACTION
        else -> EventCategory.OTHER
    }

/** One event with the text the log shows for it, resolved once per composition. */
data class EventRow(
    /** Stable across reads, unique within the log. */
    val key: String,
    val event: HealEvent,
    val title: String,
    val sim: String?,
) {
    val detail: String? get() = event.technicalDetail
}

/**
 * Keys that identify events across reads. Events carry no id, so identical (time, op, SIM) tuples are told apart
 * by their order of occurrence.
 */
fun eventKeys(events: List<HealEvent>): List<String> {
    val seen = HashMap<String, Int>()
    return events.map { event ->
        val base = "${event.timestampMs}|${event.op}|${event.subId}"
        val occurrence = seen.merge(base, 1, Int::plus)!! - 1
        "$base|$occurrence"
    }
}

/**
 * Event log filter. Category chips widen each other (repairs or your actions); the failures chip and the search
 * query narrow the result.
 */
data class EventFilter(
    val failures: Boolean = false,
    val repairs: Boolean = false,
    val userActions: Boolean = false,
    val query: String = "",
) {
    val active: Boolean get() = failures || repairs || userActions || query.isNotBlank()

    fun matches(row: EventRow): Boolean {
        if (failures && row.event.ok) return false
        if (repairs || userActions) {
            val category = eventCategory(row.event.op)
            val wanted =
                (repairs && category == EventCategory.REPAIR) ||
                    (userActions && category == EventCategory.USER_ACTION)
            if (!wanted) return false
        }
        val needle = query.trim()
        return needle.isEmpty() || listOfNotNull(row.title, row.sim, row.detail).any { it.contains(needle, true) }
    }
}

/** One plain-text log line: date and time, title, SIM, outcome, technical detail. */
fun exportLine(
    dateTime: String,
    row: EventRow,
    outcome: String,
): String =
    listOfNotNull(dateTime, row.title, row.sim, outcome, row.detail?.replace('\n', ' '))
        .joinToString(" · ")

/** Availability as a percentage figure, floored to one decimal so any downtime keeps it below 100. */
fun availabilityFigure(
    readyMs: Long,
    observedMs: Long,
    locale: Locale,
): String {
    val tenths = readyMs * 1000 / observedMs
    val format = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }
    return format.format(tenths / 10.0)
}

fun percentSign(locale: Locale): String = DecimalFormatSymbols.getInstance(locale).percent.toString()

/**
 * Time spent in each state over [fromMs, toMs], longest first. Time no segment covers is reported under a null
 * key.
 */
fun <K> durationsBy(
    segments: List<LaneSegment>,
    fromMs: Long,
    toMs: Long,
    key: (LaneSegment) -> K,
): List<Pair<K?, Long>> {
    val totals = LinkedHashMap<K?, Long>()
    var covered = 0L
    segments.forEach { segment ->
        val length = segment.endMs - segment.startMs
        covered += length
        totals.merge(key(segment), length, Long::plus)
    }
    val uncovered = (toMs - fromMs) - covered
    if (uncovered > 0) totals.merge(null, uncovered, Long::plus)
    return totals.entries.map { it.key to it.value }.sortedByDescending { it.second }
}

/** Steps between axis ticks, in minutes; sub-day steps divide a day so ticks land on the same clock times daily. */
private val TickStepsMinutes =
    listOf(15L, 30L, 60L, 120L, 180L, 360L, 720L) + listOf(1L, 2L, 7L, 14L, 28L).map { it * DAY_MINUTES }

/** A time-axis tick and whether it marks a whole day (label with a date) rather than a clock time. */
data class AxisTick(
    val atMs: Long,
    val day: Boolean,
)

/**
 * Up to [maxTicks] ticks strictly inside (fromMs, toMs) at round local times: the smallest step from
 * [TickStepsMinutes] that keeps the count within bounds. Ticks follow wall-clock time, so they stay on round
 * hours across daylight-saving changes.
 */
fun axisTicks(
    fromMs: Long,
    toMs: Long,
    zone: ZoneId,
    maxTicks: Int = 4,
): List<AxisTick> {
    if (toMs <= fromMs) return emptyList()
    return TickStepsMinutes.firstNotNullOfOrNull { ticksFor(it, fromMs, toMs, zone, maxTicks) }.orEmpty()
}

/** Ticks for one step, or null when there would be more than [limit]. */
private fun ticksFor(
    stepMinutes: Long,
    fromMs: Long,
    toMs: Long,
    zone: ZoneId,
    limit: Int,
): List<AxisTick>? {
    val ticks = mutableListOf<AxisTick>()
    var day = localDay(fromMs, zone)
    val lastDay = localDay(toMs, zone)
    while (!day.isAfter(lastDay)) {
        val times =
            if (stepMinutes < DAY_MINUTES) {
                (0 until DAY_MINUTES step stepMinutes).map { LocalTime.MIN.plusMinutes(it) }
            } else if (day.toEpochDay() % (stepMinutes / DAY_MINUTES) == 0L) {
                listOf(LocalTime.MIN)
            } else {
                emptyList()
            }
        for (time in times) {
            val at =
                day
                    .atTime(time)
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli()
            if (at <= fromMs || at >= toMs) continue
            ticks += AxisTick(at, day = stepMinutes >= DAY_MINUTES)
            if (ticks.size > limit) return null
        }
        day = day.plusDays(1)
    }
    return ticks
}

/** The calendar day [ms] falls on in [zone]. */
fun localDay(
    ms: Long,
    zone: ZoneId,
): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
