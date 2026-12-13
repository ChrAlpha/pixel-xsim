package dev.chralpha.pixelxsim.ui.overview

import androidx.annotation.StringRes
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.RadioGeneration
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.ProblemReason
import dev.chralpha.pixelxsim.ui.callingSim
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.components.problems
import dev.chralpha.pixelxsim.ui.dataSim
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/** The hero's answer to "will backup calls reach my calling SIM right now?". */
internal enum class Verdict(
    val tone: Tone,
    @StringRes val label: Int,
) {
    READY(Tone.GOOD, R.string.overview_verdict_ready),
    ATTENTION(Tone.BAD, R.string.overview_verdict_attention),
    NO_PAIR(Tone.WARNING, R.string.overview_verdict_no_pair),
    OUTDATED(Tone.WARNING, R.string.overview_verdict_outdated),
}

/** Null while the first observation of a usable daemon is still on its way. */
internal fun AppUiState.verdict(): Verdict? {
    if (legacyDaemon || versionMismatch) return Verdict.OUTDATED
    val problems = problems() ?: return null
    return when {
        !pairConfirmed -> Verdict.NO_PAIR
        problems.isEmpty() -> Verdict.READY
        else -> Verdict.ATTENTION
    }
}

/** One stop on the way from the calling SIM to its carrier. */
internal enum class Hop { CALLING_SIM, MOBILE_NETWORK, WIFI, DATA_SIM, VPN, TUNNEL, CARRIER }

internal data class PathNode(
    val hop: Hop,
    val tone: Tone,
    /** SIM nodes open that SIM's page. */
    val subId: Int? = null,
    /** Why this hop fails; set on [Tone.BAD] nodes. */
    val failure: ProblemReason? = null,
)

internal data class CallPath(
    val calling: SimStatus,
    val data: SimStatus?,
    val nodes: List<PathNode>,
) {
    /** The first failing hop from the calling SIM outwards, i.e. the root cause. */
    val broken: PathNode? get() = nodes.firstOrNull { it.tone == Tone.BAD }

    /** Whether the path runs through iwlan, so tunnel and VPN details matter. */
    val tunnelled: Boolean get() = nodes.any { it.hop == Hop.TUNNEL }
}

/**
 * How calls reach the confirmed calling SIM. Over iwlan (Wi-Fi calling or backup calling) the path runs through
 * the transport network, any VPN that captures iwlan, and the carrier's ePDG tunnel. While IMS is not registered
 * the expected backup path over the data SIM is shown. Null without a confirmed calling SIM.
 */
internal fun callPath(snapshot: DaemonSnapshot): CallPath? {
    val calling = snapshot.callingSim ?: return null
    val data = snapshot.dataSim?.takeIf { it.subId != calling.subId }
    val tech = ImsTech.fromCode(calling.imsTechCode)
    val registered = calling.imsRegistered
    val carrier =
        when {
            registered == null -> PathNode(Hop.CARRIER, Tone.NEUTRAL)
            registered && tech != ImsTech.UNKNOWN -> PathNode(Hop.CARRIER, Tone.GOOD)
            else -> PathNode(Hop.CARRIER, Tone.BAD, failure = ProblemReason.ImsNotRegistered)
        }
    val source = PathNode(Hop.CALLING_SIM, Tone.NEUTRAL, subId = calling.subId)
    val iwlan = tech == ImsTech.WIFI || tech == ImsTech.CROSS_SIM || (tech == ImsTech.UNKNOWN && data != null)
    if (!iwlan) {
        val radio = PathNode(Hop.MOBILE_NETWORK, if (carrier.tone == Tone.GOOD) Tone.GOOD else Tone.NEUTRAL)
        return CallPath(calling, data, listOf(source, radio, carrier))
    }
    val transport =
        when (calling.iwlan?.networkConnected) {
            true -> Tone.GOOD
            false -> Tone.BAD
            null -> Tone.NEUTRAL
        }.let { tone ->
            val failure = ProblemReason.IwlanNetworkDown.takeIf { tone == Tone.BAD }
            if (tech == ImsTech.WIFI || data == null) {
                PathNode(Hop.WIFI, tone, failure = failure)
            } else {
                PathNode(Hop.DATA_SIM, tone, subId = data.subId, failure = failure)
            }
        }
    val covering = snapshot.vpns.filter { it.coversUid1000 }
    val vpn =
        covering.firstOrNull()?.let { first ->
            val failure =
                if (covering.any { it.ownerPackage == CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE }) {
                    ProblemReason.VpnByGoogleBlocksIwlan
                } else {
                    ProblemReason.ThirdPartyVpnBlocksIwlan(first.ownerPackage)
                }
            PathNode(Hop.VPN, Tone.BAD, failure = failure)
        }
    val tunnel =
        when (calling.iwlan?.epdgConnected) {
            true -> PathNode(Hop.TUNNEL, Tone.GOOD)
            false -> PathNode(Hop.TUNNEL, Tone.BAD, failure = ProblemReason.EpdgTunnelDown)
            null -> PathNode(Hop.TUNNEL, Tone.NEUTRAL)
        }
    return CallPath(calling, data, listOfNotNull(source, transport, vpn, tunnel, carrier))
}

/** How calls reach this SIM now. A deregistered SIM keeps reporting its last technology, which no longer applies. */
internal fun SimStatus.callTech(): ImsTech =
    if (imsRegistered == false) ImsTech.UNKNOWN else ImsTech.fromCode(imsTechCode)

/** The cellular generation a SIM is camped on; voice registration first, data as fallback. */
internal fun SimStatus.radio(): RadioGeneration =
    RadioGeneration.fromNetworkType(voiceNetworkType.takeIf { it != 0 } ?: dataNetworkType)

/** Operations the daemon records when a repair changed something; user actions and recovery are not repairs. */
private val REPAIR_OPS = setOf("carrier_config", "enable_switches", "kick_cross_sim", "vpn_exclusion")

/** The most recent successful repair in an oldest-first event list. */
internal fun lastRepair(events: List<HealEvent>): HealEvent? = events.lastOrNull { it.ok && it.op in REPAIR_OPS }

/** The newest [count] events, newest first. */
internal fun recentEvents(
    events: List<HealEvent>,
    count: Int = 3,
): List<HealEvent> = events.takeLast(count).asReversed()

internal const val DAY_MS = 24 * 60 * 60 * 1000L

/** Start of the availability window: the daemon's start, at most one day back. */
internal fun availabilityFrom(
    snapshot: DaemonSnapshot,
    nowMs: Long,
): Long = maxOf(snapshot.daemonStartTimeMs, nowMs - DAY_MS)

/** "98.6%": rounded down, so any outage keeps the figure below 100%. */
internal fun formatAvailability(
    value: Double,
    locale: Locale,
): String =
    NumberFormat
        .getPercentInstance(locale)
        .apply {
            maximumFractionDigits = 1
            roundingMode = RoundingMode.FLOOR
        }.format(value)

/** Tone of the automatic repair state, matching the Activity lane. */
internal fun autoRepairTone(
    enabled: Boolean,
    health: WatchdogHealth,
): Tone =
    if (!enabled) {
        Tone.NEUTRAL
    } else {
        when (health) {
            WatchdogHealth.HEALTHY -> Tone.GOOD
            WatchdogHealth.DEGRADED, WatchdogHealth.RECOVERING -> Tone.WARNING
            WatchdogHealth.BLOCKED_BY_VPN -> Tone.BAD
            WatchdogHealth.IDLE -> Tone.NEUTRAL
        }
    }
