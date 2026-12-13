package dev.chralpha.pixelxsim.ui.components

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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.theme.XsimTheme

/** Up/down chevron for anything that expands in place. */
@Composable
fun ExpandIcon(
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    Icon(
        painterResource(if (expanded) R.drawable.ic_keyboard_arrow_up else R.drawable.ic_keyboard_arrow_down),
        contentDescription = null,
        modifier = modifier.size(20.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Spoken state of an expandable element. */
@Composable
fun expandedStateDescription(expanded: Boolean): String =
    stringResource(if (expanded) R.string.details_expanded else R.string.details_collapsed)

/**
 * Technical text (daemon errors, event detail, CarrierConfig keys): English, monospace, selectable so it can be
 * copied, on an inset surface.
 */
@Composable
fun TechnicalText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(modifier.fillMaxWidth(), color = XsimTheme.surfaces.inset, shape = MaterialTheme.shapes.medium) {
        SelectionContainer {
            Text(
                text,
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A "Details" toggle that reveals [text] as [TechnicalText]. A [header] shares the toggle's line, which then sits
 * at its end.
 */
@Composable
fun TechnicalDetails(
    text: String,
    modifier: Modifier = Modifier,
    header: (@Composable RowScope.() -> Unit)? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val state = expandedStateDescription(open)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (header != null) {
                header()
                Spacer(Modifier.weight(1f))
            }
            TextButton(
                onClick = { open = !open },
                modifier = Modifier.semantics { stateDescription = state },
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(stringResource(R.string.details))
                Spacer(Modifier.width(4.dp))
                ExpandIcon(open, Modifier.size(18.dp))
            }
        }
        AnimatedVisibility(open) {
            // Without a header the toggle's text is outdented by its padding; align the block with that text.
            TechnicalText(text, Modifier.padding(start = if (header == null) 8.dp else 0.dp, bottom = 8.dp))
        }
    }
}
