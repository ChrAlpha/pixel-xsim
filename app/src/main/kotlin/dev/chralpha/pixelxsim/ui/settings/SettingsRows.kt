package dev.chralpha.pixelxsim.ui.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.components.BusyIndicator
import dev.chralpha.pixelxsim.ui.components.SettingsRow
import dev.chralpha.pixelxsim.ui.components.SwitchRow
import dev.chralpha.pixelxsim.ui.components.TechnicalDetails
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.components.role
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.tabular

/** Start inset of row text: list item padding, a 24 dp icon and its gap. Aligns content under a row's title. */
private val RowTextInset = 56.dp

/** Trailing progress for the row whose action is running. */
internal fun busyTrailing(busy: Boolean): (@Composable () -> Unit)? = if (busy) ({ BusyIndicator() }) else null

/** A read-only value with tabular figures; [live] announces changes politely. */
@Composable
internal fun StatRow(
    title: String,
    value: String,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    live: Boolean = false,
) {
    ListItem(
        headlineContent = { Text(title) },
        modifier =
            modifier.semantics(mergeDescendants = true) {
                if (live) liveRegion = LiveRegionMode.Polite
            },
        supportingContent = {
            Text(
                value,
                style = LocalTextStyle.current.tabular,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingContent = {
            Icon(
                painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** A state the user should know about, with a toned icon and optional technical [details] behind a disclosure. */
@Composable
internal fun NoticeRow(
    title: String,
    tone: Tone,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    body: String? = null,
    details: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(modifier) {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent =
                body?.let {
                    { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                },
            leadingContent = {
                Icon(painterResource(icon), contentDescription = null, tint = tone.role.color)
            },
            trailingContent = trailing,
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        if (details != null) {
            TechnicalDetails(details, Modifier.padding(start = RowTextInset - 8.dp, end = 16.dp, bottom = 4.dp))
        }
    }
}
