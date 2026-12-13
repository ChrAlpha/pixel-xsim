package dev.chralpha.pixelxsim.ui.activity

import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.LaneSegment
import dev.chralpha.pixelxsim.core.model.LaneTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

class ActivityModelTest {
    private val hour = 3_600_000L

    @Test
    fun windowsNeverStartBeforeTheDaemon() {
        val now = 100 * hour
        assertEquals(94 * hour, ActivityWindow.SIX_HOURS.startMs(now, daemonStartMs = 10 * hour))
        assertEquals(76 * hour, ActivityWindow.DAY.startMs(now, daemonStartMs = 10 * hour))
        assertEquals(90 * hour, ActivityWindow.DAY.startMs(now, daemonStartMs = 90 * hour))
        assertEquals(10 * hour, ActivityWindow.SINCE_START.startMs(now, daemonStartMs = 10 * hour))
    }

    @Test
    fun opsMapToCategories() {
        listOf("carrier_config", "enable_switches", "kick_cross_sim", "vpn_exclusion", "watchdog").forEach {
            assertEquals(it, EventCategory.REPAIR, eventCategory(it))
        }
        listOf("set_switches", "reset_carrier", "restore", "restore_AUTO_DATA", "restore_IWLAN_EXCLUSION").forEach {
            assertEquals(it, EventCategory.USER_ACTION, eventCategory(it))
        }
        assertEquals(EventCategory.OTHER, eventCategory("something_new"))
    }

    private val kick = row("kick_cross_sim", ok = true, detail = "2")
    private val failedKick = row("kick_cross_sim", ok = false, error = "Write could not be verified")
    private val switches = row("set_switches", sim = "Home Mobile · SIM 2")
    private val failedRestore = row("restore_AUTO_DATA", ok = false)
    private val other = row("something_new")
    private val all = listOf(kick, failedKick, switches, failedRestore, other)

    @Test
    fun noFilterShowsEverything() {
        assertFalse(EventFilter().active)
        assertEquals(all, all.filter(EventFilter()::matches))
    }

    @Test
    fun categoryChipsWidenEachOther() {
        assertEquals(listOf(kick, failedKick), all.filter(EventFilter(repairs = true)::matches))
        assertEquals(listOf(switches, failedRestore), all.filter(EventFilter(userActions = true)::matches))
        assertEquals(
            listOf(kick, failedKick, switches, failedRestore),
            all.filter(EventFilter(repairs = true, userActions = true)::matches),
        )
    }

    @Test
    fun failuresAndSearchNarrow() {
        assertEquals(listOf(failedKick, failedRestore), all.filter(EventFilter(failures = true)::matches))
        assertEquals(listOf(failedKick), all.filter(EventFilter(failures = true, repairs = true)::matches))
        // Title, SIM label and technical detail are searched, ignoring case and surrounding blanks.
        assertEquals(listOf(failedKick), all.filter(EventFilter(query = " could NOT ")::matches))
        assertEquals(listOf(switches), all.filter(EventFilter(query = "home mobile")::matches))
        assertEquals(listOf(failedRestore), all.filter(EventFilter(query = "title restore_auto")::matches))
        assertTrue(all.none(EventFilter(query = "zzz")::matches))
        assertTrue(EventFilter(query = "zzz").active)
    }

    @Test
    fun keysAreUniqueEvenForIdenticalEvents() {
        val event = HealEvent(1_000, "carrier_config", 1)
        val keys = eventKeys(listOf(event, event, HealEvent(1_000, "carrier_config", 2), event))
        assertEquals(4, keys.toSet().size)
        // A key depends only on the event and earlier identical events, so later events never shift it.
        assertEquals(keys.take(2), eventKeys(listOf(event, event)))
    }

    @Test
    fun exportLineListsWhatTheRowShows() {
        val line = exportLine("Dec 13, 2026 9:02 AM", failedKick.copy(sim = "Home Mobile · SIM 2"), "Failed")
        assertEquals(
            "Dec 13, 2026 9:02 AM · title kick_cross_sim · Home Mobile · SIM 2 · Failed · Write could not be verified",
            line,
        )
        val multiline = row("watchdog", detail = "first", error = "second")
        assertEquals("t · title watchdog · OK · first second", exportLine("t", multiline, "OK"))
    }

    @Test
    fun availabilityIsFlooredSoDowntimeNeverReadsAsFullAvailability() {
        assertEquals("100", availabilityFigure(1_000, 1_000, Locale.US))
        assertEquals("99.9", availabilityFigure(999_999, 1_000_000, Locale.US))
        assertEquals("98.2", availabilityFigure(84_900, 86_400, Locale.US))
        assertEquals("29", availabilityFigure(29, 100, Locale.US))
        assertEquals("0", availabilityFigure(0, 100, Locale.US))
        assertEquals("98,2", availabilityFigure(84_900, 86_400, Locale.GERMANY))
        assertEquals("%", percentSign(Locale.SIMPLIFIED_CHINESE))
    }

    @Test
    fun durationsGroupByStateAndReportUncoveredTime() {
        val segments =
            listOf(
                LaneSegment(20, 50, LaneTone.GOOD),
                LaneSegment(50, 60, LaneTone.BAD),
                LaneSegment(60, 100, LaneTone.GOOD),
            )
        assertEquals(
            listOf(LaneTone.GOOD to 70L, null to 20L, LaneTone.BAD to 10L),
            durationsBy(segments, 0, 100) { it.tone },
        )
        assertEquals(listOf(null to 100L), durationsBy(emptyList(), 0, 100) { it.tone })
    }

    private val shanghai = ZoneId.of("Asia/Shanghai")

    private fun at(
        text: String,
        zone: ZoneId = shanghai,
    ) = LocalDateTime
        .parse(text)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun clock(
        ms: Long,
        zone: ZoneId = shanghai,
    ) = java.time.Instant
        .ofEpochMilli(ms)
        .atZone(zone)
        .toLocalTime()
        .toString()

    @Test
    fun ticksLandOnRoundLocalTimes() {
        val day = axisTicks(at("2026-12-12T12:26"), at("2026-12-13T12:26"), shanghai)
        assertEquals(listOf("18:00", "00:00", "06:00", "12:00"), day.map { clock(it.atMs) })
        assertTrue(day.none { it.day })

        val sixHours = axisTicks(at("2026-12-13T06:26"), at("2026-12-13T12:26"), shanghai)
        assertEquals(listOf("08:00", "10:00", "12:00"), sixHours.map { clock(it.atMs) })

        val week = axisTicks(at("2026-12-07T12:00"), at("2026-12-13T12:00"), shanghai)
        assertTrue(week.size in 2..4)
        assertTrue(week.all { it.day && clock(it.atMs) == "00:00" })

        assertEquals(emptyList<AxisTick>(), axisTicks(at("2026-12-13T12:00"), at("2026-12-13T12:00"), shanghai))
    }

    @Test
    fun ticksFollowWallClockAcrossDaylightSaving() {
        val newYork = ZoneId.of("America/New_York")
        // 2026-03-08 02:00 local does not exist; the day is 23 hours long.
        val ticks = axisTicks(at("2026-03-07T20:30", newYork), at("2026-03-08T20:30", newYork), newYork)
        assertEquals(listOf("00:00", "06:00", "12:00", "18:00"), ticks.map { clock(it.atMs, newYork) })
    }

    @Test
    fun daysFollowTheLocalCalendar() {
        assertEquals(LocalDate.parse("2026-12-13"), localDay(at("2026-12-13T00:10"), shanghai))
        assertEquals(LocalDate.parse("2026-12-12"), localDay(at("2026-12-12T23:50"), shanghai))
        // 2026-12-13 00:10 in Shanghai is still 12 December in UTC.
        assertEquals(LocalDate.parse("2026-12-12"), localDay(at("2026-12-13T00:10"), ZoneOffset.UTC))
    }

    private fun row(
        op: String,
        ok: Boolean = true,
        detail: String = "",
        error: String? = null,
        sim: String? = null,
    ) = EventRow("key-$op-$ok", HealEvent(0, op, detail = detail, ok = ok, error = error), "title $op", sim)
}
