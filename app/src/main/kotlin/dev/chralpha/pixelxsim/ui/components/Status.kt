package dev.chralpha.pixelxsim.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.ui.theme.StatusRole
import dev.chralpha.pixelxsim.ui.theme.XsimTheme

/** Semantic tone of a status. Colour only ever encodes tone. */
enum class Tone { GOOD, WARNING, BAD, NEUTRAL }

val Tone.role: StatusRole
    @Composable get() =
        when (this) {
            Tone.GOOD -> XsimTheme.status.good
            Tone.WARNING -> XsimTheme.status.warning
            Tone.BAD -> XsimTheme.status.bad
            Tone.NEUTRAL -> XsimTheme.status.neutral
        }

@Composable
fun StatusDot(
    tone: Tone,
    modifier: Modifier = Modifier,
) {
    Box(modifier.size(8.dp).clip(CircleShape).background(tone.role.color))
}

/** Pill with a tone dot; announced politely when it changes. */
@Composable
fun StatusChip(
    label: String,
    tone: Tone,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        shape = CircleShape,
        color = tone.role.container,
        contentColor = tone.role.onContainer,
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusDot(tone)
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}
