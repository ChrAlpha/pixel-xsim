package dev.chralpha.pixelxsim.ui.overview

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import dev.chralpha.pixelxsim.ui.autoRepairLabelRes
import dev.chralpha.pixelxsim.ui.components.BusyIndicator
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.rememberHaptics

/** One lobe of the nine-sided cookie: the shape turns by this much as it blooms. */
private const val LOBE_DEGREES = 40f

/**
 * The hero's primary control (FlClash's start toggle): a large shape that is a circle while automatic repair is
 * off and blooms into a nine-sided cookie when it is on. The animation runs once per change. The label and the
 * repair state sit below; the whole column is the touch target.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AutoRepairToggle(
    checked: Boolean,
    health: WatchdogHealth,
    enabled: Boolean,
    busy: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val morph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie9Sided) }
    val progress by animateFloatAsState(
        if (checked) 1f else 0f,
        MaterialTheme.motionScheme.slowSpatialSpec(),
        label = "autoRepairShape",
    )
    val colors = MaterialTheme.colorScheme
    val active = enabled && !busy
    val container by animateColorAsState(
        when {
            !active -> XsimTheme.surfaces.inset
            checked -> colors.primary
            else -> colors.secondaryContainer
        },
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "autoRepairContainer",
    )
    val content =
        when {
            !active -> colors.onSurface.copy(alpha = 0.38f)
            checked -> colors.onPrimary
            else -> colors.onSecondaryContainer
        }
    Column(
        modifier
            .widthIn(max = 120.dp)
            .toggleable(
                value = checked,
                interactionSource = interaction,
                indication = null,
                enabled = active,
                role = Role.Switch,
            ) {
                haptics.toggle(it)
                onCheckedChange(it)
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        rotationZ = progress * LOBE_DEGREES
                        shape = MorphShape(morph, progress)
                        clip = true
                    }.background(container)
                    .indication(interaction, ripple()),
            )
            if (busy) {
                BusyIndicator(Modifier.size(32.dp))
            } else {
                Icon(
                    painterResource(R.drawable.ic_autorenew),
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = content,
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.overview_auto_repair),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(autoRepairLabelRes(checked, health)),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** [Morph] at [progress], scaled to the layout size; Material shapes are normalized to a unit square. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private class MorphShape(
    private val morph: Morph,
    private val progress: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val path = morph.toPath(progress)
        path.transform(Matrix().apply { scale(size.width, size.height) })
        return Outline.Generic(path)
    }
}
