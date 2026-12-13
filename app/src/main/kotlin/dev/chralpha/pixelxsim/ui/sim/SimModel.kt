package dev.chralpha.pixelxsim.ui.sim

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.RadioGeneration
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.backupCallingReady
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.labelRes

/** What a SIM does for backup calling. */
internal enum class SimRole(
    @StringRes val label: Int,
    @StringRes val summary: Int,
    @DrawableRes val icon: Int,
) {
    DATA(R.string.role_data, R.string.sim_role_data_summary, R.drawable.ic_swap_vert),
    CALLING(R.string.role_calling, R.string.sim_role_calling_summary, R.drawable.ic_phone_in_talk),
    UNASSIGNED(R.string.role_unassigned, R.string.sim_role_unassigned_summary, R.drawable.ic_sim_card),
}

internal fun DaemonSnapshot.roleOf(subId: Int): SimRole =
    when (subId) {
        defaultDataSubId -> SimRole.DATA
        confirmedCallingSubId -> SimRole.CALLING
        else -> SimRole.UNASSIGNED
    }

/** The radio the SIM uses now: its data bearer, or its voice bearer when it carries no data. */
internal fun SimStatus.radioGeneration(): RadioGeneration =
    RadioGeneration.fromNetworkType(dataNetworkType).takeIf { it != RadioGeneration.UNKNOWN }
        ?: RadioGeneration.fromNetworkType(voiceNetworkType)

/** How calls reach this SIM: ready, registered over a transport that is down, not registered, or unknown. */
internal fun SimStatus.callsTone(): Tone =
    when (imsRegistered) {
        null -> Tone.NEUTRAL
        false -> Tone.BAD
        true -> if (backupCallingReady()) Tone.GOOD else Tone.WARNING
    }

/** The value shown for calls; null registration reads as unknown. */
@StringRes
internal fun SimStatus.callsLabel(): Int =
    when (imsRegistered) {
        null -> R.string.unknown_value
        false -> R.string.ims_unregistered
        true ->
            when (val tech = ImsTech.fromCode(imsTechCode)) {
                ImsTech.UNKNOWN -> R.string.sim_calls_registered
                else -> tech.labelRes()
            }
    }

internal enum class TunnelState(
    @StringRes val label: Int,
    val tone: Tone,
) {
    CONNECTED(R.string.sim_iwlan_connected, Tone.GOOD),
    TUNNEL_DOWN(R.string.sim_iwlan_tunnel_down, Tone.BAD),
    NO_NETWORK(R.string.sim_iwlan_no_network, Tone.BAD),
}

internal fun IwlanSubState.tunnelState(): TunnelState =
    when {
        !networkConnected -> TunnelState.NO_NETWORK
        !epdgConnected -> TunnelState.TUNNEL_DOWN
        else -> TunnelState.CONNECTED
    }

/**
 * Required CarrierConfig state. Missing keys matter only for a SIM with a role; an unassigned SIM is measured
 * against the calling role it could take, so its gaps are informational.
 */
internal fun SimStatus.carrierTone(role: SimRole): Tone =
    when {
        role == SimRole.UNASSIGNED -> Tone.NEUTRAL
        missingCarrierConfigKeys.isEmpty() -> Tone.GOOD
        else -> Tone.WARNING
    }

/** A SIM that could receive backup calls, and the SIMs whose earlier overrides block that pairing (F5). */
internal data class CallingCandidate(
    val sim: SimStatus,
    val conflicts: List<SimStatus>,
) {
    val selectable: Boolean get() = conflicts.isEmpty()
}

/**
 * Every active SIM except [data]. Pairing fails while the data SIM carries calling overrides or a candidate
 * carries data overrides from Pixel XSIM; each such SIM needs its own CarrierConfig reset first.
 */
internal fun DaemonSnapshot.callingCandidates(data: SimStatus): List<CallingCandidate> =
    subs
        .filter { it.subId != data.subId }
        .map { sim ->
            CallingCandidate(
                sim,
                listOfNotNull(
                    data.takeIf { managedCarrierRoles[it.subId] == false },
                    sim.takeIf { managedCarrierRoles[it.subId] == true },
                ),
            )
        }

/**
 * The candidate to show as selected: the user's [chosen] SIM while it stays selectable, otherwise the confirmed
 * calling SIM, otherwise the only selectable candidate.
 */
internal fun selectedCandidate(
    candidates: List<CallingCandidate>,
    chosen: Int?,
    confirmed: Int?,
): CallingCandidate? {
    val selectable = candidates.filter { it.selectable }
    return selectable.firstOrNull { it.sim.subId == chosen }
        ?: selectable.firstOrNull { it.sim.subId == confirmed }
        ?: selectable.singleOrNull()
}
