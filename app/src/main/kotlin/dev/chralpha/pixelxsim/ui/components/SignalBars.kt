package dev.chralpha.pixelxsim.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R

/** Four rising bars, [level] of them filled, like the status bar's cellular signal icon. */
@Composable
fun SignalBars(
    level: Int,
    modifier: Modifier = Modifier,
) {
    val bars = level.coerceIn(0, 4)
    val filled = MaterialTheme.colorScheme.onSurfaceVariant
    val empty = MaterialTheme.colorScheme.outlineVariant
    val description = stringResource(R.string.signal_bars, bars)
    Canvas(modifier.size(width = 18.dp, height = 14.dp).semantics { contentDescription = description }) {
        val gap = 2.dp.toPx()
        val bar = (size.width - gap * 3) / 4
        val radius = CornerRadius(1.dp.toPx())
        repeat(4) { index ->
            val height = size.height * (index + 1) / 4
            val slot = if (layoutDirection == LayoutDirection.Rtl) 3 - index else index
            drawRoundRect(
                color = if (index < bars) filled else empty,
                topLeft = Offset((bar + gap) * slot, size.height - height),
                size = Size(bar, height),
                cornerRadius = radius,
            )
        }
    }
}
