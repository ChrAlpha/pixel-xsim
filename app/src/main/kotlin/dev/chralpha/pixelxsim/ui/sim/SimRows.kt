package dev.chralpha.pixelxsim.ui.sim

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.components.BusyIndicator
import dev.chralpha.pixelxsim.ui.components.SettingsRow
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.components.role
import dev.chralpha.pixelxsim.ui.theme.rememberHaptics

/**
 * A read-only status value. The leading glyph takes the [tone] colour; rows with a tone are announced when they
 * change.
 */
@Composable
internal fun StatusRow(
    title: String,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    summary: String? = null,
    tone: Tone? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        modifier = modifier.semantics { if (tone != null) liveRegion = LiveRegionMode.Polite },
        supportingContent = summary?.let { { Text(it) } },
        leadingContent = {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = (tone ?: Tone.NEUTRAL).role.color,
            )
        },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** Four rising bars with [level] of them filled, the way the status bar draws cellular signal. */
@Composable
internal fun SignalBars(
    level: Int,
    modifier: Modifier = Modifier,
) {
    val bars = level.coerceIn(0, 4)
    val description = stringResource(R.string.sim_signal, bars)
    val filled = MaterialTheme.colorScheme.onSurfaceVariant
    val empty = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.size(20.dp).semantics { contentDescription = description }) {
        val gap = size.width / 10f
        val barWidth = (size.width - gap * 3) / 4
        repeat(4) { index ->
            val height = size.height * (index + 1) / 4f
            drawRoundRect(
                color = if (index < bars) filled else empty,
                topLeft = Offset(index * (barWidth + gap), size.height - height),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 3),
            )
        }
    }
}

/** `SwitchRow` whose switch gives way to a progress indicator while [busy]. */
@Composable
internal fun ProgressSwitchRow(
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
    SettingsRow(
        title,
        modifier =
            modifier.toggleable(checked, enabled = enabled, role = Role.Switch) {
                haptics.toggle(it)
                onCheckedChange(it)
            },
        summary = summary,
        icon = icon,
        enabled = enabled,
    ) {
        Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
            if (busy) BusyIndicator() else Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

/** A row that reveals technical text below it; the text is selectable so it can be copied. */
@Composable
internal fun DisclosureRow(
    title: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    @DrawableRes icon: Int,
    content: @Composable () -> Unit,
) {
    Column(Modifier.animateContentSize()) {
        Surface(onClick = { onExpandedChange(!expanded) }, color = Color.Transparent) {
            SettingsRow(title, icon = icon) {
                Icon(
                    painterResource(
                        if (expanded) R.drawable.ic_keyboard_arrow_up else R.drawable.ic_keyboard_arrow_down,
                    ),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (expanded) {
            SelectionContainer(Modifier.padding(start = 56.dp, end = 16.dp, bottom = 16.dp)) { content() }
        }
    }
}
