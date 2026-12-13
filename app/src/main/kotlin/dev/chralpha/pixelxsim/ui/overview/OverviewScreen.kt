package dev.chralpha.pixelxsim.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.ui.AppActions
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.PendingAction
import dev.chralpha.pixelxsim.ui.ProblemReason
import dev.chralpha.pixelxsim.ui.callingSim
import dev.chralpha.pixelxsim.ui.components.BusyIndicator
import dev.chralpha.pixelxsim.ui.components.LoadingScreen
import dev.chralpha.pixelxsim.ui.components.StatusChip
import dev.chralpha.pixelxsim.ui.components.StatusPill
import dev.chralpha.pixelxsim.ui.components.XsimCard
import dev.chralpha.pixelxsim.ui.components.XsimDimens
import dev.chralpha.pixelxsim.ui.components.XsimScreen
import dev.chralpha.pixelxsim.ui.components.problemTitle
import dev.chralpha.pixelxsim.ui.components.problems
import dev.chralpha.pixelxsim.ui.components.repairable
import dev.chralpha.pixelxsim.ui.dataSim
import dev.chralpha.pixelxsim.ui.formatDuration
import dev.chralpha.pixelxsim.ui.labelRes
import dev.chralpha.pixelxsim.ui.relativeTime
import dev.chralpha.pixelxsim.ui.rememberNow
import dev.chralpha.pixelxsim.ui.shell.Navigator
import dev.chralpha.pixelxsim.ui.shell.Tab
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import dev.chralpha.pixelxsim.ui.theme.tabular
import dev.chralpha.pixelxsim.ui.updatedAgo

/** Below this content width the overview is one column of cards; at or above it, two. */
private val TwoColumnWidth = 600.dp

/**
 * The home tab. Answers at a glance whether backup calls reach the calling SIM right now and, if not, why: a status
 * hero with the automatic repair toggle, the call path, tiles for the SIMs, VPN and repair, availability over the
 * last day and the latest daemon events.
 */
@Composable
fun OverviewScreen(
    state: AppUiState,
    actions: AppActions,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val now = rememberNow()
    val snapshot = state.snapshot
    val verdict = state.verdict()
    XsimScreen(
        title = stringResource(R.string.nav_overview),
        modifier = modifier,
        subtitle = snapshot?.let { updatedAgo(it.timestampMs, now) },
        actions = { StatusPill(state, actions::fixNow, navigator::openConfirmSims) },
        refreshing = state.refreshing,
        onRefresh = actions::refresh,
    ) { padding ->
        if (verdict == null) {
            LoadingScreen(Modifier.padding(padding))
            return@XsimScreen
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= TwoColumnWidth
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(XsimDimens.PagePadding),
                verticalArrangement = Arrangement.spacedBy(XsimDimens.CardSpacing),
            ) {
                val hero = @Composable { HeroCard(state, verdict, now, actions, navigator) }
                if (snapshot == null || verdict == Verdict.OUTDATED) {
                    hero()
                    return@Column
                }
                val path = callPath(snapshot)
                val pathCard = @Composable { path?.let { CallPathCard(it, snapshot, now, navigator) } }
                val tiles = @Composable { OverviewTiles(snapshot, navigator) }
                val availability =
                    @Composable { AvailabilityCard(state.timeline, snapshot, now, { navigator.openTab(Tab.ACTIVITY) }) }
                val recent =
                    @Composable {
                        if (state.events.isNotEmpty()) {
                            RecentActivityCard(state.events, now, { navigator.openTab(Tab.ACTIVITY) })
                        }
                    }
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(XsimDimens.CardSpacing)) {
                        CardColumn {
                            hero()
                            pathCard()
                            availability()
                        }
                        CardColumn {
                            tiles()
                            recent()
                        }
                    }
                } else {
                    hero()
                    pathCard()
                    tiles()
                    availability()
                    recent()
                }
            }
        }
    }
}

@Composable
private fun RowScope.CardColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(XsimDimens.CardSpacing),
        content = content,
    )
}

@Composable
private fun HeroCard(
    state: AppUiState,
    verdict: Verdict,
    now: Long,
    actions: AppActions,
    navigator: Navigator,
) {
    XsimCard {
        when (verdict) {
            Verdict.OUTDATED -> OutdatedHero(state, actions)
            Verdict.NO_PAIR -> NoPairHero(navigator)
            Verdict.READY, Verdict.ATTENTION -> state.snapshot?.let { StatusHero(state, it, verdict, actions) }
        }
        if (verdict != Verdict.OUTDATED) state.snapshot?.let { HeroCells(state, it, now) }
    }
}

@Composable
private fun StatusHero(
    state: AppUiState,
    snapshot: DaemonSnapshot,
    verdict: Verdict,
    actions: AppActions,
) {
    val calling = snapshot.callingSim
    val problems = state.problems().orEmpty()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StatusChip(stringResource(verdict.label), verdict.tone)
            Spacer(Modifier.height(4.dp))
            Text(
                calling?.displayName ?: stringResource(R.string.unknown_value),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val tech = calling?.callTech() ?: ImsTech.UNKNOWN
            val dataSim = snapshot.dataSim?.takeIf { it.subId != calling?.subId }
            Text(
                if (tech == ImsTech.CROSS_SIM && dataSim != null) {
                    stringResource(R.string.overview_reach_cross_sim, dataSim.displayName)
                } else {
                    stringResource(tech.labelRes())
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(16.dp))
        AutoRepairToggle(
            checked = snapshot.watchdogEnabled,
            health = snapshot.watchdogHealth,
            enabled = state.canRepair || (state.available && snapshot.watchdogEnabled),
            busy = state.pending == PendingAction.AutoRepair,
            onCheckedChange = actions::setAutoRepair,
        )
    }
    if (problems.isNotEmpty()) ProblemList(problems)
    if (problems.any { it.repairable }) {
        FilledTonalButton(
            onClick = actions::fixNow,
            enabled = state.canRepair,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.pending == PendingAction.FixNow) {
                BusyIndicator(Modifier.size(ButtonDefaults.IconSize))
            } else {
                Icon(painterResource(R.drawable.ic_build), null, Modifier.size(ButtonDefaults.IconSize))
            }
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.issue_action_repair))
        }
    }
}

/** What stands between the calling SIM and backup calls, in the daemon's words turned into the user's. */
@Composable
private fun ProblemList(problems: List<ProblemReason>) {
    Surface(color = XsimTheme.surfaces.block, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            problems.forEach { problem ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_error),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = XsimTheme.status.bad.color,
                    )
                    Text(problemTitle(problem), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun NoPairHero(navigator: Navigator) {
    StatusChip(stringResource(Verdict.NO_PAIR.label), Verdict.NO_PAIR.tone)
    Text(stringResource(R.string.overview_no_pair_body), style = MaterialTheme.typography.bodyLarge)
    Button(onClick = navigator::openConfirmSims, modifier = Modifier.fillMaxWidth()) {
        Icon(painterResource(R.drawable.ic_sim_card), null, Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.issue_action_confirm_sims))
    }
}

/** A daemon this app cannot drive: the only safe step is to stop it and start the current one. */
@Composable
private fun OutdatedHero(
    state: AppUiState,
    actions: AppActions,
) {
    StatusChip(stringResource(Verdict.OUTDATED.label), Verdict.OUTDATED.tone)
    val connected = state.connected
    Text(
        if (state.legacyDaemon || connected == null) {
            stringResource(R.string.legacy_daemon)
        } else {
            stringResource(R.string.version_mismatch, connected.versionCode, state.appVersionCode)
        },
        style = MaterialTheme.typography.bodyLarge,
    )
    Button(onClick = actions::stopDaemon, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
        if (state.pending == PendingAction.Stop) {
            BusyIndicator(Modifier.size(ButtonDefaults.IconSize))
        } else {
            Icon(painterResource(R.drawable.ic_power_settings_new), null, Modifier.size(ButtonDefaults.IconSize))
        }
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.overview_stop_daemon))
    }
}

@Composable
private fun HeroCells(
    state: AppUiState,
    snapshot: DaemonSnapshot,
    now: Long,
) {
    val locale = LocalConfiguration.current.locales[0]
    val repair = lastRepair(state.events)
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HeroCell(
            stringResource(R.string.overview_running_for),
            formatDuration(now - snapshot.daemonStartTimeMs, locale),
            Modifier.weight(1f),
        )
        HeroCell(
            stringResource(R.string.overview_last_repair),
            repair?.let { relativeTime(it.timestampMs, now) } ?: stringResource(R.string.overview_no_repairs),
            Modifier.weight(1f),
        )
    }
}

@Composable
private fun HeroCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(modifier.fillMaxHeight(), color = XsimTheme.surfaces.block, shape = MaterialTheme.shapes.large) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(value, style = MaterialTheme.typography.titleMedium.tabular)
        }
    }
}
