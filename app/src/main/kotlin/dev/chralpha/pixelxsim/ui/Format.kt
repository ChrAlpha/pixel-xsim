package dev.chralpha.pixelxsim.ui

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.RadioGeneration
import dev.chralpha.pixelxsim.core.model.Setting
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import kotlinx.coroutines.delay
import java.util.Date
import java.util.Locale

@StringRes
fun ImsTech.labelRes(): Int =
    when (this) {
        ImsTech.LTE -> R.string.ims_lte
        ImsTech.NR -> R.string.ims_nr
        ImsTech.WIFI -> R.string.ims_wifi
        ImsTech.CROSS_SIM -> R.string.ims_cross_sim
        ImsTech.THREE_G -> R.string.ims_3g
        ImsTech.UNKNOWN -> R.string.ims_unregistered
    }

@StringRes
fun RadioGeneration.labelRes(): Int =
    when (this) {
        RadioGeneration.NR -> R.string.radio_nr
        RadioGeneration.LTE -> R.string.radio_lte
        RadioGeneration.G3 -> R.string.radio_3g
        RadioGeneration.G2 -> R.string.radio_2g
        RadioGeneration.IWLAN -> R.string.radio_iwlan
        RadioGeneration.UNKNOWN -> R.string.radio_none
    }

/** Auto-repair state as the user sees it: off unless enabled, otherwise the watchdog's health. */
@StringRes
fun autoRepairLabelRes(
    enabled: Boolean,
    health: WatchdogHealth,
): Int =
    if (!enabled) {
        R.string.health_off
    } else {
        when (health) {
            WatchdogHealth.IDLE -> R.string.health_idle
            WatchdogHealth.HEALTHY -> R.string.health_healthy
            WatchdogHealth.DEGRADED -> R.string.health_degraded
            WatchdogHealth.BLOCKED_BY_VPN -> R.string.health_blocked
            WatchdogHealth.RECOVERING -> R.string.health_recovering
        }
    }

@StringRes
fun Setting.labelRes(): Int =
    when (this) {
        Setting.AUTO_DATA -> R.string.auto_data_switch
        Setting.CROSS_SIM -> R.string.cross_sim
        Setting.IWLAN_EXCLUSION -> R.string.iwlan_exclusion
    }

/** A localized title for a daemon event. The event's `detail`/`error` text is technical and English. */
@Composable
fun eventTitle(event: HealEvent): String {
    val op = event.op
    if (op.startsWith(RESTORE_PREFIX)) {
        val setting = Setting.entries.firstOrNull { it.name == op.removePrefix(RESTORE_PREFIX) }
        if (setting != null) return stringResource(R.string.event_restore_setting, stringResource(setting.labelRes()))
    }
    return stringResource(
        when (op) {
            "carrier_config" -> R.string.event_carrier_config
            "enable_switches" -> R.string.event_enable_switches
            "kick_cross_sim" -> R.string.event_kick
            "reset_carrier" -> R.string.event_reset_carrier
            "restore" -> R.string.event_restore
            "set_switches" -> R.string.event_set_switches
            "vpn_exclusion" -> R.string.event_vpn_exclusion
            "watchdog" -> R.string.event_watchdog
            else -> R.string.event_unknown
        },
    )
}

private const val RESTORE_PREFIX = "restore_"

/** Technical text attached to an event, for an explicit "details" disclosure only. */
val HealEvent.technicalDetail: String?
    get() =
        listOfNotNull(
            detail.takeIf {
                it.isNotBlank()
            },
            error?.takeIf { it.isNotBlank() },
        ).joinToString("\n").ifBlank { null }

/** "Carrier · SIM 1" style label; slot index is zero-based on the platform. */
@Composable
fun SimStatus.label(): String = stringResource(R.string.sim_label, displayName, slotIndex + 1)

fun DaemonSnapshot.sim(subId: Int?): SimStatus? = subs.firstOrNull { it.subId == subId }

val DaemonSnapshot.callingSim: SimStatus? get() = sim(confirmedCallingSubId)

val DaemonSnapshot.dataSim: SimStatus? get() = sim(defaultDataSubId)

/** Wall clock for relative times; screenshot tests pin it. */
val LocalClock = staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

/** Wall-clock milliseconds, re-read every [periodMs] while composed, for relative times. */
@Composable
fun rememberNow(periodMs: Long = 30_000L): Long {
    val clock = LocalClock.current
    var now by remember(clock) { mutableLongStateOf(clock()) }
    LaunchedEffect(clock, periodMs) {
        while (true) {
            delay(periodMs)
            now = clock()
        }
    }
    return now
}

/** "Updated 2 minutes ago", localized by the platform. */
@Composable
fun updatedAgo(
    atMs: Long,
    nowMs: Long,
): String =
    if (nowMs - atMs < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.updated_just_now)
    } else {
        stringResource(R.string.updated_ago, relativeTime(atMs, nowMs))
    }

/** "5 minutes ago" / "5 分钟前", localized by the platform. */
fun relativeTime(
    atMs: Long,
    nowMs: Long,
): String =
    DateUtils
        .getRelativeTimeSpanString(atMs, nowMs, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)
        .toString()

/** Clock time honouring the user's 12/24-hour setting. */
@Composable
fun clockTime(atMs: Long): String {
    val context = LocalContext.current
    LocalConfiguration.current
    return DateFormat.getTimeFormat(context).format(Date(atMs))
}

/** Date and clock time, e.g. for exports and older events. */
@Composable
fun dateTime(atMs: Long): String {
    val context = LocalContext.current
    LocalConfiguration.current
    val date = DateFormat.getMediumDateFormat(context).format(Date(atMs))
    return "$date ${DateFormat.getTimeFormat(context).format(Date(atMs))}"
}

/** "3 hr, 12 min" / "3小时12分钟" via ICU. Shows at most two units; under a minute shows seconds. */
fun formatDuration(
    ms: Long,
    locale: Locale = Locale.getDefault(),
): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val days = totalSeconds / 86_400
    val hours = (totalSeconds % 86_400) / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val parts =
        when {
            days > 0 -> listOf(Measure(days, MeasureUnit.DAY), Measure(hours, MeasureUnit.HOUR))
            hours > 0 -> listOf(Measure(hours, MeasureUnit.HOUR), Measure(minutes, MeasureUnit.MINUTE))
            minutes > 0 -> listOf(Measure(minutes, MeasureUnit.MINUTE))
            else -> listOf(Measure(totalSeconds, MeasureUnit.SECOND))
        }.filter { it.number.toLong() > 0 || it.unit == MeasureUnit.SECOND }
    return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).formatMeasures(*parts.toTypedArray())
}
