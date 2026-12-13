package dev.chralpha.pixelxsim.ui.overview

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.RadioGeneration
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.backupCallingReady
import dev.chralpha.pixelxsim.ui.autoRepairLabelRes
import dev.chralpha.pixelxsim.ui.callingSim
import dev.chralpha.pixelxsim.ui.components.CardHeader
import dev.chralpha.pixelxsim.ui.components.StatusChip
import dev.chralpha.pixelxsim.ui.components.StatusDot
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.components.XsimCard
import dev.chralpha.pixelxsim.ui.components.XsimDimens
import dev.chralpha.pixelxsim.ui.dataSim
import dev.chralpha.pixelxsim.ui.labelRes
import dev.chralpha.pixelxsim.ui.shell.Navigator
import dev.chralpha.pixelxsim.ui.shell.Tab

/** Below this width per unit of font scale, tiles stack one per row so large text does not truncate them. */
private val TwoUpWidth = 320.dp

/**
 * Small cards for the calling and data SIMs, the VPN, and automatic repair: two per row, or one per row when the
 * user's font scale leaves too little room for two (FlClash divides the width by the text scale the same way).
 */
@Composable
internal fun OverviewTiles(
    snapshot: DaemonSnapshot,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val openSettings = { navigator.openTab(Tab.SETTINGS) }
    val tiles =
        listOf<@Composable (Modifier) -> Unit>(
            { CallingTile(snapshot, navigator, it) },
            { DataTile(snapshot, navigator, it) },
            { VpnTile(snapshot, openSettings, it) },
            { RepairTile(snapshot, openSettings, it) },
        )
    BoxWithConstraints(modifier) {
        val twoUp = maxWidth / LocalDensity.current.fontScale >= TwoUpWidth
        Column(verticalArrangement = Arrangement.spacedBy(XsimDimens.CardSpacing)) {
            if (twoUp) {
                tiles.chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(XsimDimens.CardSpacing),
                    ) {
                        row.forEach { tile -> tile(Modifier.weight(1f).fillMaxHeight()) }
                    }
                }
            } else {
                tiles.forEach { tile -> tile(Modifier) }
            }
        }
    }
}

@Composable
private fun Tile(
    title: String,
    @DrawableRes icon: Int,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    XsimCard(modifier, onClick) {
        CardHeader(title, icon = icon, chevron = onClick != null)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
private fun TileValue(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun TileLine(
    text: String,
    tone: Tone? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (tone != null) StatusDot(tone)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CallingTile(
    snapshot: DaemonSnapshot,
    navigator: Navigator,
    modifier: Modifier,
) {
    val sim = snapshot.callingSim
    Tile(
        stringResource(R.string.role_calling),
        R.drawable.ic_phone_in_talk,
        onClick = if (sim == null) navigator::openConfirmSims else ({ navigator.openSim(sim.subId) }),
        modifier = modifier,
    ) {
        if (sim == null) {
            TileValue(stringResource(R.string.role_unassigned))
        } else {
            TileValue(sim.displayName)
            TileLine(
                stringResource(sim.callTech().labelRes()),
                if (sim.backupCallingReady()) Tone.GOOD else Tone.BAD,
            )
            RadioLine(sim)
        }
    }
}

@Composable
private fun DataTile(
    snapshot: DaemonSnapshot,
    navigator: Navigator,
    modifier: Modifier,
) {
    val sim = snapshot.dataSim
    Tile(
        stringResource(R.string.role_data),
        R.drawable.ic_sim_card,
        onClick = sim?.let { { navigator.openSim(it.subId) } },
        modifier = modifier,
    ) {
        if (sim == null) {
            TileValue(stringResource(R.string.role_unassigned))
        } else {
            TileValue(sim.displayName)
            sim.operatorName?.takeIf { it.isNotBlank() }?.let { TileLine(it) }
            RadioLine(sim)
            if (sim.roaming == true) StatusChip(stringResource(R.string.overview_roaming), Tone.WARNING)
        }
    }
}

@Composable
private fun VpnTile(
    snapshot: DaemonSnapshot,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val covering = snapshot.vpns.filter { it.coversUid1000 }
    val names =
        covering
            .ifEmpty { snapshot.vpns }
            .map {
                if (it.ownerPackage ==
                    CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE
                ) {
                    stringResource(R.string.overview_vpn_google)
                } else {
                    it.ownerPackage
                }
            }.distinct()
    Tile(stringResource(R.string.overview_path_vpn), R.drawable.ic_vpn_lock, onClick, modifier) {
        TileValue(names.joinToString().ifEmpty { stringResource(R.string.overview_vpn_none) })
        when {
            covering.isNotEmpty() -> TileLine(stringResource(R.string.overview_vpn_covers), Tone.BAD)
            snapshot.vpns.isNotEmpty() -> TileLine(stringResource(R.string.overview_vpn_bypassed), Tone.GOOD)
            snapshot.vpnByGoogleExcludesIwlan == true -> TileLine(stringResource(R.string.iwlan_exclusion))
        }
    }
}

@Composable
private fun RepairTile(
    snapshot: DaemonSnapshot,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Tile(stringResource(R.string.overview_tile_repair), R.drawable.ic_autorenew, onClick, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot(autoRepairTone(snapshot.watchdogEnabled, snapshot.watchdogHealth))
            TileValue(stringResource(autoRepairLabelRes(snapshot.watchdogEnabled, snapshot.watchdogHealth)))
        }
        TileLine(pluralStringResource(R.plurals.overview_repairs, snapshot.totalRecoveries, snapshot.totalRecoveries))
    }
}

/** Radio generation and signal bars; bars only while the SIM has service. */
@Composable
private fun RadioLine(sim: SimStatus) {
    val radio = sim.radio()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(radio.labelRes()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val level = sim.signalLevel
        if (radio != RadioGeneration.UNKNOWN && level != null) SignalBars(level)
    }
}

/** Four rising bars, [level] of them filled, like the status bar's signal icon. */
@Composable
private fun SignalBars(level: Int) {
    val filled = MaterialTheme.colorScheme.onSurface
    val empty = MaterialTheme.colorScheme.outlineVariant
    val description = stringResource(R.string.overview_signal_bars, level.coerceIn(0, 4))
    Canvas(Modifier.size(width = 18.dp, height = 14.dp).semantics { contentDescription = description }) {
        val gap = 2.dp.toPx()
        val bar = (size.width - gap * 3) / 4
        val radius = CornerRadius(1.dp.toPx())
        repeat(4) { index ->
            val height = size.height * (index + 1) / 4
            val x =
                (bar + gap) * index.let { if (layoutDirection == LayoutDirection.Rtl) 3 - it else it }
            drawRoundRect(
                color = if (index < level) filled else empty,
                topLeft = Offset(x, size.height - height),
                size = Size(bar, height),
                cornerRadius = radius,
            )
        }
    }
}
