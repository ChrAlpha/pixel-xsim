package dev.chralpha.pixelxsim.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.rememberHaptics

class SettingsGroupScope internal constructor() {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    fun row(content: @Composable () -> Unit) {
        rows += content
    }
}

/**
 * A Pixel Settings style group: each row is its own surface separated by a 2 dp gap; the group's outer corners
 * are large and inner corners small. Optional [title] above and one-sentence [footer] below.
 */
@Composable
fun SettingsGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    content: SettingsGroupScope.() -> Unit,
) {
    val rows = SettingsGroupScope().apply(content).rows
    Column(modifier) {
        if (title != null) SectionTitle(title)
        Column(verticalArrangement = Arrangement.spacedBy(XsimDimens.GroupGap)) {
            rows.forEachIndexed { index, row ->
                Surface(shape = segmentShape(index, rows.size), color = XsimTheme.surfaces.card) { row() }
            }
        }
        if (footer != null) {
            Text(
                footer,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val Large = 24.dp
private val Small = 4.dp

/** Shape of row [index] of [count] in a group, for lazy lists that cannot use [SettingsGroup]. */
fun segmentShape(
    index: Int,
    count: Int,
) = RoundedCornerShape(
    topStart = if (index == 0) Large else Small,
    topEnd = if (index == 0) Large else Small,
    bottomStart = if (index == count - 1) Large else Small,
    bottomEnd = if (index == count - 1) Large else Small,
)

/** Base row. [summary] shows the current value or one short explanation, not both. */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
) {
    val alpha = if (enabled) 1f else 0.38f
    ListItem(
        headlineContent = { Text(title, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)) },
        modifier = modifier,
        supportingContent =
            summary?.let {
                { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)) }
            },
        leadingContent =
            icon?.let {
                {
                    Icon(
                        painterResource(it),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                    )
                }
            },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** Opens another page or the system; whole row is the target. */
@Composable
fun NavigationRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    @DrawableRes trailingIcon: Int = R.drawable.ic_chevron_right,
    enabled: Boolean = true,
) {
    Surface(onClick = onClick, enabled = enabled, color = Color.Transparent, modifier = modifier) {
        SettingsRow(title, summary = summary, icon = icon, enabled = enabled) {
            Icon(
                painterResource(trailingIcon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A switch whose whole row toggles, with toggle haptics. While [busy] (its change is running) the switch gives way
 * to a progress indicator and the row does not toggle.
 */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    val haptics = rememberHaptics()
    val active = enabled && !busy
    SettingsRow(
        title,
        modifier =
            modifier.toggleable(checked, enabled = active, role = Role.Switch) {
                haptics.toggle(it)
                onCheckedChange(it)
            },
        summary = summary,
        icon = icon,
        enabled = active,
    ) {
        Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
            if (busy) BusyIndicator() else Switch(checked = checked, onCheckedChange = null, enabled = active)
        }
    }
}

/** Read-only label/value row. */
@Composable
fun ValueRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
) {
    SettingsRow(title, modifier, summary = value, icon = icon)
}

/** Runs an action, optionally destructive (error-coloured title). */
@Composable
fun ActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    destructive: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
) {
    Surface(onClick = onClick, enabled = enabled, color = Color.Transparent, modifier = modifier) {
        val alpha = if (enabled) 1f else 0.38f
        val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        ListItem(
            headlineContent = { Text(title, color = tint.copy(alpha = alpha)) },
            supportingContent =
                summary?.let {
                    { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)) }
                },
            leadingContent =
                icon?.let {
                    {
                        Icon(
                            painterResource(it),
                            contentDescription = null,
                            tint =
                                (if (destructive) tint else MaterialTheme.colorScheme.onSurfaceVariant).copy(
                                    alpha = alpha,
                                ),
                        )
                    }
                },
            trailingContent = trailing,
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}
