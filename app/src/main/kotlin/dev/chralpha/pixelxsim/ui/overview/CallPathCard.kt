package dev.chralpha.pixelxsim.ui.overview

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.ui.components.CardHeader
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.components.XsimCard
import dev.chralpha.pixelxsim.ui.components.problemTitle
import dev.chralpha.pixelxsim.ui.components.role
import dev.chralpha.pixelxsim.ui.labelRes
import dev.chralpha.pixelxsim.ui.relativeTime
import dev.chralpha.pixelxsim.ui.shell.Navigator
import dev.chralpha.pixelxsim.ui.theme.XsimTheme

private val NodeSize = 40.dp

/**
 * How a call reaches the calling SIM, drawn as a row of hops joined by links. Each link takes the tone of the hop
 * it leads into; the first failing hop is spelled out below. SIM hops open their SIM. Screen readers get one
 * summary with an action per SIM instead of a focus stop per node.
 */
@Composable
internal fun CallPathCard(
    path: CallPath,
    snapshot: DaemonSnapshot,
    now: Long,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    XsimCard(modifier) {
        CardHeader(stringResource(R.string.overview_call_path), icon = R.drawable.ic_route)
        PathDiagram(path, navigator)
        path.broken?.failure?.let { failure ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    painterResource(R.drawable.ic_error),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = XsimTheme.status.bad.color,
                )
                Text(problemTitle(failure), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (path.tunnelled && snapshot.detailObservedAtMs > 0) {
            Text(
                stringResource(R.string.overview_tunnel_checked, relativeTime(snapshot.detailObservedAtMs, now)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PathDiagram(
    path: CallPath,
    navigator: Navigator,
) {
    val labels = path.nodes.map { nodeLabel(it, path) }
    val description =
        stringResource(
            R.string.overview_path_description,
            path.nodes
                .mapIndexed { index, node ->
                    val state =
                        when {
                            node.hop == Hop.CALLING_SIM -> null
                            node.failure != null -> problemTitle(node.failure)
                            node.tone == Tone.GOOD -> stringResource(R.string.overview_path_working)
                            else -> stringResource(R.string.overview_path_unknown)
                        }
                    state?.let { stringResource(R.string.overview_path_node, labels[index], it) } ?: labels[index]
                }.joinToString("; "),
        )
    val openActions =
        path.nodes.mapIndexedNotNull { index, node ->
            node.subId?.let { subId ->
                CustomAccessibilityAction(stringResource(R.string.overview_open_sim, labels[index])) {
                    navigator.openSim(subId)
                    true
                }
            }
        }
    val links = path.nodes.map { linkColor(it.tone) }
    Box(
        Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = description
            customActions = openActions
        },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val slot = size.width / path.nodes.size
            val y = 4.dp.toPx() + NodeSize.toPx() / 2
            val inset = NodeSize.toPx() / 2 + 4.dp.toPx()
            val rtl = layoutDirection == LayoutDirection.Rtl
            for (index in 1 until path.nodes.size) {
                val start = slot * (index - 0.5f) + inset
                val end = slot * (index + 0.5f) - inset
                if (end <= start) continue
                drawLine(
                    color = links[index],
                    start = Offset(if (rtl) size.width - start else start, y),
                    end = Offset(if (rtl) size.width - end else end, y),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            path.nodes.forEachIndexed { index, node ->
                PathNodeView(
                    node,
                    labels[index],
                    onClick = node.subId?.let { subId -> { navigator.openSim(subId) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PathNodeView(
    node: PathNode,
    label: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val (container, content) =
        when (node.tone) {
            Tone.NEUTRAL -> XsimTheme.surfaces.inset to MaterialTheme.colorScheme.onSurfaceVariant
            else -> node.tone.role.container to node.tone.role.onContainer
        }
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(NodeSize).clip(CircleShape).background(container),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(node.hop.icon),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = content,
            )
        }
        Text(
            label,
            modifier = Modifier.padding(horizontal = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun linkColor(tone: Tone): Color =
    when (tone) {
        Tone.NEUTRAL -> MaterialTheme.colorScheme.outlineVariant
        else -> tone.role.color
    }

@get:DrawableRes
private val Hop.icon: Int
    get() =
        when (this) {
            Hop.CALLING_SIM -> R.drawable.ic_phone_in_talk
            Hop.MOBILE_NETWORK -> R.drawable.ic_signal_cellular_alt
            Hop.WIFI -> R.drawable.ic_wifi
            Hop.DATA_SIM -> R.drawable.ic_sim_card
            Hop.VPN -> R.drawable.ic_vpn_lock
            Hop.TUNNEL -> R.drawable.ic_lock
            Hop.CARRIER -> R.drawable.ic_cell_tower
        }

@Composable
private fun nodeLabel(
    node: PathNode,
    path: CallPath,
): String =
    when (node.hop) {
        Hop.CALLING_SIM -> path.calling.displayName
        Hop.MOBILE_NETWORK -> stringResource(path.calling.radio().labelRes())
        Hop.WIFI -> stringResource(R.string.radio_iwlan)
        Hop.DATA_SIM -> path.data?.displayName.orEmpty()
        Hop.VPN -> stringResource(R.string.overview_path_vpn)
        Hop.TUNNEL -> stringResource(R.string.overview_path_tunnel)
        Hop.CARRIER -> stringResource(R.string.overview_path_carrier)
    }
