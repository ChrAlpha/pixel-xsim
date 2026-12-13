package dev.chralpha.pixelxsim.ui.activity

import android.icu.text.ListFormatter
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.Lane
import dev.chralpha.pixelxsim.core.model.LaneSegment
import dev.chralpha.pixelxsim.core.model.LaneTone
import dev.chralpha.pixelxsim.ui.clockTime
import dev.chralpha.pixelxsim.ui.components.CardHeader
import dev.chralpha.pixelxsim.ui.components.XsimCard
import dev.chralpha.pixelxsim.ui.formatDuration
import dev.chralpha.pixelxsim.ui.labelRes
import dev.chralpha.pixelxsim.ui.theme.StatusColors
import dev.chralpha.pixelxsim.ui.theme.Surfaces
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.tabular
import java.time.ZoneId
import kotlin.math.roundToInt

/** One swimlane per [Lane] over [fromMs, toMs] with a shared time axis. */
@Composable
fun TimelineCard(
    lanes: Map<Lane, List<LaneSegment>>,
    fromMs: Long,
    toMs: Long,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
    XsimCard(modifier) {
        CardHeader(stringResource(R.string.activity_timeline_title), icon = R.drawable.ic_schedule)
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            lanes.forEach { (lane, segments) -> LaneRow(lane, segments, fromMs, toMs) }
            TimeAxis(fromMs, toMs, zone)
        }
    }
}

@StringRes
private fun Lane.nameRes(): Int =
    when (this) {
        Lane.BACKUP_CALLING -> R.string.activity_lane_backup_calling
        Lane.CALL_PATH -> R.string.activity_lane_call_path
        Lane.EPDG -> R.string.activity_lane_epdg
        Lane.DATA_ROAMING -> R.string.activity_lane_roaming
        Lane.VPN -> R.string.activity_lane_vpn
        Lane.AUTO_REPAIR -> R.string.activity_lane_auto_repair
    }

/** What a segment's tone means on its lane; the call path names the technology carrying calls. */
@StringRes
fun stateLabelRes(
    lane: Lane,
    segment: LaneSegment,
): Int {
    val tone = segment.tone
    if (tone == LaneTone.UNKNOWN) {
        return if (lane == Lane.BACKUP_CALLING || lane == Lane.CALL_PATH) {
            R.string.activity_state_no_pair
        } else {
            R.string.activity_state_unknown
        }
    }
    return when (lane) {
        Lane.BACKUP_CALLING ->
            if (tone == LaneTone.GOOD) R.string.activity_state_ready else R.string.activity_state_not_ready
        Lane.CALL_PATH -> (segment.imsTech ?: ImsTech.UNKNOWN).labelRes()
        Lane.EPDG ->
            when (tone) {
                LaneTone.GOOD -> R.string.activity_state_connected
                LaneTone.BAD -> R.string.activity_state_disconnected
                else -> R.string.activity_state_not_used
            }
        Lane.DATA_ROAMING ->
            if (tone == LaneTone.WARNING) R.string.activity_state_roaming else R.string.activity_state_home
        Lane.VPN -> if (tone == LaneTone.BAD) R.string.activity_state_vpn_blocks else R.string.activity_state_vpn_clear
        Lane.AUTO_REPAIR ->
            when (tone) {
                LaneTone.GOOD -> R.string.health_healthy
                LaneTone.WARNING -> R.string.health_recovering
                LaneTone.BAD -> R.string.health_blocked
                else -> R.string.activity_state_repair_idle
            }
    }
}

@Composable
private fun LaneRow(
    lane: Lane,
    segments: List<LaneSegment>,
    fromMs: Long,
    toMs: Long,
) {
    val locale = LocalConfiguration.current.locales[0]
    val name = stringResource(lane.nameRes())
    val noData = stringResource(R.string.activity_state_no_data)
    val current =
        segments.lastOrNull()?.takeIf { it.endMs >= toMs }?.let { stringResource(stateLabelRes(lane, it)) } ?: noData
    val shares =
        durationsBy(segments, fromMs, toMs) { stateLabelRes(lane, it) }.map { (label, ms) ->
            stringResource(
                R.string.activity_lane_share,
                label?.let { stringResource(it) } ?: noData,
                formatDuration(ms, locale),
            )
        }
    val description =
        stringResource(
            R.string.activity_lane_description,
            name,
            current,
            ListFormatter.getInstance(locale).format(shares),
        )
    Column(
        Modifier.clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row {
            Text(
                name,
                modifier = Modifier.weight(1f).alignByBaseline().padding(end = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                current,
                modifier = Modifier.alignByBaseline(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LaneBar(lane, segments, fromMs, toMs)
    }
}

private val BarHeight = 20.dp
private val SegmentGap = 2.dp

/** Incidents shorter than this still show, widened around their true position. */
private val MinIncidentWidth = 4.dp

/** A stretch of the bar: a segment, or time no segment covers (null). */
private class Piece(
    val startMs: Long,
    val endMs: Long,
    val segment: LaneSegment?,
)

private fun pieces(
    segments: List<LaneSegment>,
    fromMs: Long,
    toMs: Long,
): List<Piece> {
    val result = mutableListOf<Piece>()
    var cursor = fromMs
    segments.forEach { segment ->
        if (segment.startMs > cursor) result += Piece(cursor, segment.startMs, null)
        result += Piece(segment.startMs, segment.endMs, segment)
        cursor = segment.endMs
    }
    if (toMs > cursor) result += Piece(cursor, toMs, null)
    return result
}

private val LaneTone?.incident: Boolean get() = this == LaneTone.BAD || this == LaneTone.WARNING

@Composable
private fun LaneBar(
    lane: Lane,
    segments: List<LaneSegment>,
    fromMs: Long,
    toMs: Long,
) {
    val status = XsimTheme.status
    val surfaces = XsimTheme.surfaces
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall
    val techLabels =
        if (lane == Lane.CALL_PATH) ImsTech.entries.associateWith { stringResource(it.labelRes()) } else emptyMap()
    val pieces = remember(segments, fromMs, toMs) { pieces(segments, fromMs, toMs) }
    Canvas(Modifier.fillMaxWidth().height(BarHeight)) {
        val span = (toMs - fromMs).coerceAtLeast(1L).toFloat()
        val gap = SegmentGap.toPx()
        val minWidth = MinIncidentWidth.toPx()

        fun bounds(piece: Piece): Pair<Float, Float> {
            var left = (piece.startMs - fromMs) / span * size.width
            var right = (piece.endMs - fromMs) / span * size.width
            if (left > 0f) left += gap / 2
            if (right < size.width) right -= gap / 2
            if (piece.segment?.tone.incident && right - left < minWidth) {
                left = ((left + right - minWidth) / 2).coerceIn(0f, (size.width - minWidth).coerceAtLeast(0f))
                right = left + minWidth
            }
            return left to right
        }

        // Incidents draw last, over a card-coloured margin, so widened ones stay distinct from neighbours.
        val (incidents, others) = pieces.partition { it.segment?.tone.incident }
        others.forEach { piece ->
            val (left, right) = bounds(piece)
            drawPiece(piece, left, right, status, surfaces)
        }
        incidents.forEach { piece ->
            val (left, right) = bounds(piece)
            drawPill(surfaces.card, left - gap / 2, right + gap / 2)
            drawPiece(piece, left, right, status, surfaces)
        }

        if (techLabels.isNotEmpty()) {
            pieces.forEach { piece ->
                val segment = piece.segment ?: return@forEach
                val tech = segment.imsTech ?: return@forEach
                val (left, right) = bounds(piece)
                val color = fill(segment.tone, status, surfaces).second
                val text = measurer.measure(techLabels.getValue(tech), labelStyle.copy(color = color), maxLines = 1)
                val padding = 8.dp.toPx()
                if (text.size.width + 2 * padding <= right - left && text.size.height <= size.height) {
                    drawText(
                        text,
                        topLeft =
                            Offset(
                                (left + right - text.size.width) / 2,
                                (size.height - text.size.height) / 2,
                            ),
                    )
                }
            }
        }
    }
}

/** Fill and content colour per tone. Incidents use full status colours; calm states use soft containers. */
private fun fill(
    tone: LaneTone?,
    status: StatusColors,
    surfaces: Surfaces,
): Pair<Color, Color> =
    when (tone) {
        LaneTone.GOOD -> status.good.container to status.good.onContainer
        LaneTone.WARNING -> status.warning.color to status.warning.onColor
        LaneTone.BAD -> status.bad.color to status.bad.onColor
        LaneTone.NEUTRAL -> status.neutral.container to status.neutral.onContainer
        LaneTone.UNKNOWN, null -> surfaces.block to status.neutral.color
    }

private fun DrawScope.drawPiece(
    piece: Piece,
    left: Float,
    right: Float,
    status: StatusColors,
    surfaces: Surfaces,
) {
    if (right <= left) return
    val tone = piece.segment?.tone
    val (color, ink) = fill(tone, status, surfaces)
    drawPill(color, left, right)
    if (tone == null || tone == LaneTone.UNKNOWN) hatch(ink.copy(alpha = 0.3f), left, right)
}

private fun DrawScope.pillRadius(width: Float) = CornerRadius(minOf(size.height, width) / 2)

private fun DrawScope.drawPill(
    color: Color,
    left: Float,
    right: Float,
) {
    if (right <= left) return
    drawRoundRect(color, Offset(left, 0f), Size(right - left, size.height), pillRadius(right - left))
}

/** Diagonal hatching marks time whose state is unknown. */
private fun DrawScope.hatch(
    color: Color,
    left: Float,
    right: Float,
) {
    val path = Path().apply { addRoundRect(RoundRect(left, 0f, right, size.height, pillRadius(right - left))) }
    val spacing = 6.dp.toPx()
    val stroke = 1.5.dp.toPx()
    clipPath(path) {
        var x = left - size.height
        while (x < right) {
            drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), stroke)
            x += spacing
        }
    }
}

/** Tick labels under the lanes, centred on their time, kept inside the card and never overlapping. */
@Composable
private fun TimeAxis(
    fromMs: Long,
    toMs: Long,
    zone: ZoneId,
) {
    val context = LocalContext.current
    val ticks = remember(fromMs, toMs, zone) { axisTicks(fromMs, toMs, zone) }
    val labels =
        ticks.map { tick ->
            if (tick.day) {
                DateUtils.formatDateTime(
                    context,
                    tick.atMs,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_ABBREV_MONTH,
                )
            } else {
                clockTime(tick.atMs)
            }
        }
    val style: TextStyle = MaterialTheme.typography.labelSmall.tabular
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Layout(
        content = { labels.forEach { Text(it, style = style, color = color, maxLines = 1) } },
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0)) }
        val width = constraints.maxWidth
        val span = (toMs - fromMs).coerceAtLeast(1L).toFloat()
        val gap = 8.dp.roundToPx()
        layout(width, placeables.maxOfOrNull { it.height } ?: 0) {
            var free = 0
            placeables.forEachIndexed { index, placeable ->
                val center = (ticks[index].atMs - fromMs) / span * width
                val x =
                    (center - placeable.width / 2f).roundToInt().coerceIn(
                        0,
                        (width - placeable.width).coerceAtLeast(0),
                    )
                if (x < free) return@forEachIndexed
                placeable.place(x, 0)
                free = x + placeable.width + gap
            }
        }
    }
}
