package dev.chralpha.pixelxsim.ui.activity

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.ui.clockTime
import dev.chralpha.pixelxsim.ui.components.EmptyState
import dev.chralpha.pixelxsim.ui.components.SectionTitle
import dev.chralpha.pixelxsim.ui.components.XsimDimens
import dev.chralpha.pixelxsim.ui.dateTime
import dev.chralpha.pixelxsim.ui.eventTitle
import dev.chralpha.pixelxsim.ui.label
import dev.chralpha.pixelxsim.ui.sim
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.rememberHaptics
import dev.chralpha.pixelxsim.ui.theme.tabular
import java.time.LocalDate
import java.time.ZoneId

/** Filter chips, search query and expanded rows; saved across configuration changes. */
@Stable
class EventLogState internal constructor(
    failures: MutableState<Boolean>,
    repairs: MutableState<Boolean>,
    userActions: MutableState<Boolean>,
    query: MutableState<String>,
    expanded: MutableState<List<String>>,
) {
    var failures by failures
    var repairs by repairs
    var userActions by userActions
    var query by query
    var expanded by expanded

    val filter: EventFilter get() = EventFilter(failures, repairs, userActions, query)

    fun toggle(key: String) {
        expanded = if (key in expanded) expanded - key else expanded + key
    }

    fun clearFilters() {
        failures = false
        repairs = false
        userActions = false
        query = ""
    }
}

@Composable
fun rememberEventLogState(): EventLogState {
    val failures = rememberSaveable { mutableStateOf(false) }
    val repairs = rememberSaveable { mutableStateOf(false) }
    val userActions = rememberSaveable { mutableStateOf(false) }
    val query = rememberSaveable { mutableStateOf("") }
    val expanded = rememberSaveable { mutableStateOf(emptyList<String>()) }
    return remember { EventLogState(failures, repairs, userActions, query, expanded) }
}

/** The log's rows, oldest first, with titles and SIM labels resolved. */
@Composable
fun eventRows(
    events: List<HealEvent>,
    snapshot: DaemonSnapshot?,
): List<EventRow> {
    val keys = remember(events) { eventKeys(events) }
    return events.mapIndexed { index, event ->
        EventRow(keys[index], event, eventTitle(event), snapshot?.sim(event.subId)?.label())
    }
}

/** Plain-text export, oldest first like a log file. */
@Composable
fun exportText(rows: List<EventRow>): String {
    val ok = stringResource(R.string.activity_event_ok)
    val failed = stringResource(R.string.event_failed)
    return rows
        .map { row -> exportLine(dateTime(row.event.timestampMs), row, if (row.event.ok) ok else failed) }
        .joinToString("\n")
}

/** Section title, search, filter chips, then [shown] (newest first) grouped by calendar day. */
fun LazyListScope.eventLogItems(
    log: EventLogState,
    shown: List<EventRow>,
    now: Long,
    zone: ZoneId,
) {
    item(key = "events-header") { EventLogHeader(log) }
    if (shown.isEmpty()) {
        item(key = "events-empty") {
            if (log.filter.active) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState(
                        R.drawable.ic_search,
                        stringResource(R.string.activity_no_matches),
                        body = stringResource(R.string.activity_no_matches_body),
                    )
                    TextButton(onClick = log::clearFilters) { Text(stringResource(R.string.activity_clear_filters)) }
                }
            } else {
                EmptyState(
                    R.drawable.ic_history,
                    stringResource(R.string.activity_no_events),
                    body = stringResource(R.string.activity_no_events_body),
                )
            }
        }
    }
    shown.groupBy { localDay(it.event.timestampMs, zone) }.forEach { (day, rows) ->
        item(key = "day-$day", contentType = "day") { DayHeader(day, localDay(now, zone), zone) }
        itemsIndexed(rows, key = { _, row -> row.key }, contentType = { _, _ -> "event" }) { index, row ->
            EventItem(
                row = row,
                shape = groupShape(index, rows.size),
                expanded = row.key in log.expanded,
                onToggle = { log.toggle(row.key) },
                modifier = Modifier.padding(bottom = XsimDimens.GroupGap),
            )
        }
    }
}

/** "Today", "Yesterday", or the weekday and date. */
@Composable
private fun DayHeader(
    day: LocalDate,
    today: LocalDate,
    zone: ZoneId,
) {
    val context = LocalContext.current
    val label =
        when (day) {
            today -> stringResource(R.string.activity_today)
            today.minusDays(1) -> stringResource(R.string.activity_yesterday)
            else ->
                DateUtils.formatDateTime(
                    context,
                    day.atStartOfDay(zone).toInstant().toEpochMilli(),
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_NO_YEAR or
                        DateUtils.FORMAT_ABBREV_ALL,
                )
        }
    Text(
        label,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EventLogHeader(log: EventLogState) {
    val haptics = rememberHaptics()
    Column(Modifier.padding(bottom = 12.dp)) {
        SectionTitle(stringResource(R.string.activity_events_title))
        SearchField(log.query, { log.query = it })
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterToggle(stringResource(R.string.activity_filter_failures), log.failures) {
                haptics.tick()
                log.failures = it
            }
            FilterToggle(stringResource(R.string.activity_filter_repairs), log.repairs) {
                haptics.tick()
                log.repairs = it
            }
            FilterToggle(stringResource(R.string.activity_filter_user_actions), log.userActions) {
                haptics.tick()
                log.userActions = it
            }
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    val container = XsimTheme.surfaces.card
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.activity_search_hint)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon =
            if (query.isEmpty()) {
                null
            } else {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.activity_search_clear))
                    }
                }
            },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = container,
                unfocusedContainerColor = container,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
    )
}

@Composable
private fun FilterToggle(
    label: String,
    selected: Boolean,
    onSelectedChange: (Boolean) -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = { onSelectedChange(!selected) },
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(containerColor = XsimTheme.surfaces.card),
        border = null,
        leadingIcon =
            if (selected) {
                {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                }
            } else {
                null
            },
    )
}

@Composable
private fun EventItem(
    row: EventRow,
    shape: RoundedCornerShape,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val detail = row.detail
    Surface(modifier.fillMaxWidth(), shape = shape, color = XsimTheme.surfaces.card) {
        val toggleLabel =
            stringResource(if (expanded) R.string.activity_hide_details else R.string.activity_show_details)
        Column(
            if (detail == null) {
                Modifier.semantics(mergeDescendants = true) {}
            } else {
                Modifier.clickable(onClickLabel = toggleLabel, onClick = onToggle)
            },
        ) {
            ListItem(
                headlineContent = { Text(row.title) },
                supportingContent = row.sim?.let { { Text(it) } },
                leadingContent = { OutcomeIcon(row.event.ok) },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(clockTime(row.event.timestampMs), style = MaterialTheme.typography.labelMedium.tabular)
                        if (detail != null) ExpandArrow(expanded)
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            AnimatedVisibility(expanded && detail != null) {
                TechnicalDetail(detail.orEmpty())
            }
        }
    }
}

@Composable
private fun ExpandArrow(expanded: Boolean) {
    Icon(
        painterResource(if (expanded) R.drawable.ic_keyboard_arrow_up else R.drawable.ic_keyboard_arrow_down),
        contentDescription = null,
        modifier = Modifier.padding(start = 4.dp).size(20.dp),
    )
}

@Composable
private fun OutcomeIcon(ok: Boolean) {
    if (ok) {
        Icon(
            painterResource(R.drawable.ic_check_circle),
            contentDescription = stringResource(R.string.activity_event_ok),
            tint = XsimTheme.status.good.color,
        )
    } else {
        Icon(
            painterResource(R.drawable.ic_error_filled),
            contentDescription = stringResource(R.string.event_failed),
            tint = XsimTheme.status.bad.color,
        )
    }
}

/** The daemon's own English text for an event, selectable for copying. */
@Composable
private fun TechnicalDetail(text: String) {
    Surface(
        Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 16.dp),
        shape = MaterialTheme.shapes.large,
        color = XsimTheme.surfaces.block,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.details),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
            }
        }
    }
}

private val GroupOuter = 24.dp
private val GroupInner = 4.dp

/** Pixel Settings grouping: large outer corners on the first and last row, small corners between rows. */
private fun groupShape(
    index: Int,
    count: Int,
): RoundedCornerShape {
    val top = if (index == 0) GroupOuter else GroupInner
    val bottom = if (index == count - 1) GroupOuter else GroupInner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}
