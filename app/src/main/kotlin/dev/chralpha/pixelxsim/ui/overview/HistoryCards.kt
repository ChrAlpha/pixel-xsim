package dev.chralpha.pixelxsim.ui.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.Lane
import dev.chralpha.pixelxsim.core.model.LaneSegment
import dev.chralpha.pixelxsim.core.model.LaneTone
import dev.chralpha.pixelxsim.core.model.TimelineAnalysis
import dev.chralpha.pixelxsim.core.model.TimelineEntry
import dev.chralpha.pixelxsim.ui.clockTime
import dev.chralpha.pixelxsim.ui.components.CardHeader
import dev.chralpha.pixelxsim.ui.components.Metric
import dev.chralpha.pixelxsim.ui.components.XsimCard
import dev.chralpha.pixelxsim.ui.eventTitle
import dev.chralpha.pixelxsim.ui.formatDuration
import dev.chralpha.pixelxsim.ui.relativeTime
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.tabular

/** Backup calling availability since the daemon started, at most the last day, as a figure and a strip. */
@Composable
internal fun AvailabilityCard(
    timeline: List<TimelineEntry>,
    snapshot: DaemonSnapshot,
    now: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val from = availabilityFrom(snapshot, now)
    val summary = remember(timeline, from, now) { TimelineAnalysis.summarize(timeline, from, now) }
    XsimCard(modifier, onClick) {
        CardHeader(stringResource(R.string.overview_availability), icon = R.drawable.ic_monitoring, chevron = true)
        val availability = summary.availability
        if (availability == null) {
            Text(
                stringResource(R.string.overview_availability_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@XsimCard
        }
        val locale = LocalConfiguration.current.locales[0]
        val window =
            if (now - from >= DAY_MS) {
                stringResource(R.string.overview_availability_last_day)
            } else {
                stringResource(R.string.overview_availability_since, formatDuration(now - from, locale))
            }
        val episodes = summary.degradedEpisodes
        Metric(
            formatAvailability(availability, locale),
            caption =
                if (episodes > 0) {
                    stringResource(
                        R.string.overview_availability_caption,
                        window,
                        pluralStringResource(R.plurals.overview_interruptions, episodes, episodes),
                    )
                } else {
                    window
                },
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val segments =
                remember(timeline, from, now) {
                    TimelineAnalysis.segments(timeline, Lane.BACKUP_CALLING, from, now)
                }
            AvailabilityStrip(segments, from, now)
            Row(Modifier.fillMaxWidth()) {
                Text(
                    clockTime(from),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall.tabular,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.overview_now),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Ready time in the good colour and outages in the bad colour over the window; unobserved time and time without a
 * confirmed pair stay on the subdued track. Outages keep a minimum width so a two-minute drop in a day still shows.
 */
@Composable
private fun AvailabilityStrip(
    segments: List<LaneSegment>,
    from: Long,
    to: Long,
) {
    val status = XsimTheme.status
    val track = XsimTheme.surfaces.inset
    Canvas(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
        drawRect(track)
        val span = (to - from).toFloat()
        if (span <= 0f) return@Canvas
        val minWidth = 3.dp.toPx()
        val rtl = layoutDirection == LayoutDirection.Rtl
        // Good first, so a widened outage is never painted over by its neighbours.
        segments.sortedBy { it.tone != LaneTone.GOOD }.forEach { segment ->
            val color =
                when (segment.tone) {
                    LaneTone.GOOD -> status.good.color
                    LaneTone.BAD -> status.bad.color
                    LaneTone.WARNING -> status.warning.color
                    LaneTone.NEUTRAL, LaneTone.UNKNOWN -> return@forEach
                }
            var start = (segment.startMs - from) / span * size.width
            var end = (segment.endMs - from) / span * size.width
            if (segment.tone != LaneTone.GOOD && end - start < minWidth) {
                end = (start + minWidth).coerceAtMost(size.width)
                start = end - minWidth
            }
            val left = if (rtl) size.width - end else start
            drawRect(color, topLeft = Offset(left, 0f), size = Size(end - start, size.height))
        }
    }
}

/** The newest daemon events; failures carry the bad tone. */
@Composable
internal fun RecentActivityCard(
    events: List<HealEvent>,
    now: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    XsimCard(modifier, onClick) {
        CardHeader(
            stringResource(R.string.overview_recent),
            icon = R.drawable.ic_history,
            chevron = true,
            trailing = {
                Text(
                    stringResource(R.string.overview_see_all),
                    modifier = Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        )
        recentEvents(events).forEach { event -> EventRow(event, now) }
    }
}

@Composable
private fun EventRow(
    event: HealEvent,
    now: Long,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            painterResource(if (event.ok) R.drawable.ic_check_circle else R.drawable.ic_error),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = if (event.ok) MaterialTheme.colorScheme.onSurfaceVariant else XsimTheme.status.bad.color,
        )
        Column(Modifier.weight(1f)) {
            Text(
                eventTitle(event),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!event.ok) {
                Text(
                    stringResource(R.string.event_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = XsimTheme.status.bad.color,
                )
            }
        }
        Text(
            relativeTime(event.timestampMs, now),
            style = MaterialTheme.typography.bodySmall.tabular,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
