package dev.chralpha.pixelxsim.ui.activity

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.Lane
import dev.chralpha.pixelxsim.core.model.LaneSegment
import dev.chralpha.pixelxsim.core.model.TimelineAnalysis
import dev.chralpha.pixelxsim.core.model.TimelineEntry
import dev.chralpha.pixelxsim.core.model.TimelineSummary
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.components.CardHeader
import dev.chralpha.pixelxsim.ui.components.EmptyState
import dev.chralpha.pixelxsim.ui.components.LoadingScreen
import dev.chralpha.pixelxsim.ui.components.Metric
import dev.chralpha.pixelxsim.ui.components.StatusPill
import dev.chralpha.pixelxsim.ui.components.XsimCard
import dev.chralpha.pixelxsim.ui.components.XsimDimens
import dev.chralpha.pixelxsim.ui.components.XsimScreen
import dev.chralpha.pixelxsim.ui.formatDuration
import dev.chralpha.pixelxsim.ui.relativeTime
import dev.chralpha.pixelxsim.ui.rememberNow
import dev.chralpha.pixelxsim.ui.shell.LocalPlatformActions
import dev.chralpha.pixelxsim.ui.shell.Navigator
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.rememberHaptics
import dev.chralpha.pixelxsim.ui.theme.tabular
import dev.chralpha.pixelxsim.ui.updatedAgo
import java.text.NumberFormat
import java.time.ZoneId

/**
 * What happened to backup calling since the daemon started: availability over a chosen window, one swimlane per
 * observed fact, and the daemon's event log. Wide windows show the timeline and the log side by side.
 */
@Composable
fun ActivityScreen(
    state: AppUiState,
    actions: AppActions,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val now = rememberNow()
    val snapshot = state.snapshot
    XsimScreen(
        title = stringResource(R.string.nav_activity),
        modifier = modifier,
        subtitle = snapshot?.let { updatedAgo(it.timestampMs, now) },
        actions = {
            StatusPill(state, actions::fixNow, navigator::openConfirmSims)
            if (state.events.isNotEmpty()) LogMenu(state)
        },
        refreshing = state.refreshing,
        onRefresh = actions::refresh,
    ) { padding ->
        when {
            state.legacyDaemon ->
                PageMessage(
                    R.drawable.ic_warning,
                    stringResource(R.string.activity_unavailable_title),
                    stringResource(R.string.legacy_daemon),
                    padding,
                )
            snapshot == null -> LoadingScreen(Modifier.padding(padding))
            state.timeline.isEmpty() && state.events.isEmpty() ->
                PageMessage(
                    R.drawable.ic_history,
                    stringResource(R.string.activity_empty_title),
                    stringResource(R.string.activity_empty_body),
                    padding,
                )
            else -> ActivityContent(state, snapshot, now, padding)
        }
    }
}

/** The timeline over one window: [fromMs, toMs] with its summary and per-lane segments. */
@Immutable
private class WindowedTimeline(
    val window: ActivityWindow,
    val fromMs: Long,
    val toMs: Long,
    /** The window reaches back to the daemon's start rather than its full length. */
    val sinceStart: Boolean,
    val summary: TimelineSummary,
    /** Lanes start at the first observation inside the window; nothing was observed before it. */
    val lanesFromMs: Long,
    val lanes: Map<Lane, List<LaneSegment>>,
)

private fun windowedTimeline(
    timeline: List<TimelineEntry>,
    window: ActivityWindow,
    daemonStartMs: Long,
    nowMs: Long,
): WindowedTimeline {
    val from = window.startMs(nowMs, daemonStartMs)
    val lanesFrom = maxOf(from, timeline.firstOrNull()?.atMs ?: from).coerceAtMost(nowMs)
    return WindowedTimeline(
        window = window,
        fromMs = from,
        toMs = nowMs,
        sinceStart = from == daemonStartMs,
        summary = TimelineAnalysis.summarize(timeline, from, nowMs),
        lanesFromMs = lanesFrom,
        lanes = Lane.entries.associateWith { TimelineAnalysis.segments(timeline, it, lanesFrom, nowMs) },
    )
}

@Composable
private fun ActivityContent(
    state: AppUiState,
    snapshot: DaemonSnapshot,
    now: Long,
    padding: PaddingValues,
) {
    var window by rememberSaveable { mutableStateOf(ActivityWindow.DAY) }
    val timeline = state.timeline
    val daemonStart = snapshot.daemonStartTimeMs
    val windowed = remember(timeline, window, daemonStart, now) { windowedTimeline(timeline, window, daemonStart, now) }
    val zone = ZoneId.systemDefault()
    val log = rememberEventLogState()
    val rows = eventRows(state.events, snapshot)
    val shown = rows.asReversed().filter { it.event.timestampMs >= windowed.fromMs && log.filter.matches(it) }

    val timelineItems: LazyListScope.() -> Unit = {
        item(key = "window") { WindowSelector(window, { window = it }, Modifier.padding(bottom = 12.dp)) }
        if (timeline.isNotEmpty()) {
            item(key = "summary") { SummaryCard(windowed, now, Modifier.padding(bottom = 12.dp)) }
            item(key = "timeline") {
                TimelineCard(
                    windowed.lanes,
                    windowed.lanesFromMs,
                    windowed.toMs,
                    zone,
                    Modifier.padding(bottom = 12.dp),
                )
            }
        }
    }
    val eventItems: LazyListScope.() -> Unit = { eventLogItems(log, shown, now, zone) }

    BoxWithConstraints(Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding()) {
        if (maxWidth >= TwoColumnMinWidth && timeline.isNotEmpty()) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(XsimDimens.PagePadding)) {
                LazyColumn(Modifier.weight(1f), contentPadding = padding.page(end = false), content = timelineItems)
                LazyColumn(Modifier.weight(1f), contentPadding = padding.page(start = false), content = eventItems)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = padding.page()) {
                timelineItems()
                eventItems()
            }
        }
    }
}

private val TwoColumnMinWidth = 600.dp

/**
 * Scaffold padding plus page margins for a list touching the [start] and/or [end] edge of the page; side-by-side
 * columns leave their inner edges to the row's spacing.
 */
@Composable
private fun PaddingValues.page(
    start: Boolean = true,
    end: Boolean = true,
): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = if (start) calculateStartPadding(direction) + XsimDimens.PagePadding else 0.dp,
        end = if (end) calculateEndPadding(direction) + XsimDimens.PagePadding else 0.dp,
        top = calculateTopPadding() + 8.dp,
        bottom = calculateBottomPadding() + XsimDimens.PagePadding,
    )
}

@Composable
private fun PageMessage(
    @DrawableRes icon: Int,
    title: String,
    body: String,
    padding: PaddingValues,
) {
    // Scrollable so pull to refresh works on an otherwise static page.
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding),
        verticalArrangement = Arrangement.Center,
    ) {
        EmptyState(icon, title, body = body)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WindowSelector(
    selected: ActivityWindow,
    onSelect: (ActivityWindow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val windows = ActivityWindow.entries
    Row(
        modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        windows.forEachIndexed { index, window ->
            val (label, description) =
                when (window) {
                    ActivityWindow.SIX_HOURS -> R.string.activity_window_6h to R.string.activity_window_6h_description
                    ActivityWindow.DAY -> R.string.activity_window_24h to R.string.activity_window_24h_description
                    ActivityWindow.SINCE_START ->
                        R.string.activity_window_all to R.string.activity_window_all_description
                }
            val descriptionText = stringResource(description)
            ToggleButton(
                checked = window == selected,
                onCheckedChange = {
                    if (window != selected) {
                        haptics.tick()
                        onSelect(window)
                    }
                },
                modifier =
                    Modifier.weight(1f).semantics {
                        role = Role.RadioButton
                        contentDescription = descriptionText
                    },
                shapes =
                    when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        windows.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                colors = ToggleButtonDefaults.colors(containerColor = XsimTheme.surfaces.card),
            ) {
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge.tabular)
            }
        }
    }
}

@Composable
private fun SummaryCard(
    windowed: WindowedTimeline,
    now: Long,
    modifier: Modifier = Modifier,
) {
    val summary = windowed.summary
    val locale = LocalConfiguration.current.locales[0]
    val measured = summary.observedMs > 0
    val unknown = stringResource(R.string.unknown_value)
    XsimCard(modifier) {
        CardHeader(stringResource(R.string.activity_summary_title), icon = R.drawable.ic_call)
        Metric(
            value = if (measured) availabilityFigure(summary.readyMs, summary.observedMs, locale) else unknown,
            unit = if (measured) percentSign(locale) else null,
            caption =
                when {
                    !measured -> stringResource(R.string.activity_availability_none)
                    windowed.sinceStart ->
                        stringResource(
                            R.string.activity_availability_since_start,
                            formatDuration(windowed.toMs - windowed.fromMs, locale),
                        )
                    windowed.window == ActivityWindow.SIX_HOURS -> stringResource(R.string.activity_availability_6h)
                    else -> stringResource(R.string.activity_availability_24h)
                },
        )
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val stat = Modifier.weight(1f).fillMaxHeight()
            Stat(
                label = stringResource(R.string.activity_stat_interruptions),
                value =
                    if (measured) NumberFormat.getIntegerInstance(locale).format(summary.degradedEpisodes) else unknown,
                modifier = stat,
            )
            Stat(
                label = stringResource(R.string.activity_stat_recovery),
                value = summary.meanRecoveryMs?.let { formatDuration(it, locale) } ?: unknown,
                modifier = stat,
            )
            Stat(
                label = stringResource(R.string.activity_stat_last),
                value =
                    summary.lastDegradedAtMs?.let { relativeTime(it, now) }
                        ?: if (measured) stringResource(R.string.activity_stat_none) else unknown,
                modifier = stat,
            )
        }
    }
}

/** A secondary figure on the card's block surface: value above, label below. */
@Composable
private fun Stat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(modifier.semantics(mergeDescendants = true) {}, MaterialTheme.shapes.large, XsimTheme.surfaces.block) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium.tabular)
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Overflow menu exporting the whole event log as plain text. */
@Composable
private fun LogMenu(state: AppUiState) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.activity_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val platform = LocalPlatformActions.current
            val subject = stringResource(R.string.activity_log_subject)
            val text = exportText(eventRows(state.events, state.snapshot))
            DropdownMenuItem(
                text = { Text(stringResource(R.string.activity_copy_log)) },
                onClick = {
                    open = false
                    platform.copy(subject, text)
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_content_copy), null) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.activity_share_log)) },
                onClick = {
                    open = false
                    platform.share(subject, text)
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_share), null) },
            )
        }
    }
}
