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
