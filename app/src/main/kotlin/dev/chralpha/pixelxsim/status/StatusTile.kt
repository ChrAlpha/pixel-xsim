package dev.chralpha.pixelxsim.status

import androidx.annotation.StringRes
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.backupCallingReady

enum class TileState { ACTIVE, INACTIVE, UNAVAILABLE }

/** What the Quick Settings tile shows, and whether a tap toggles automatic repair instead of opening the app. */
data class TileModel(
    val state: TileState,
    @StringRes val subtitle: Int,
    val toggles: Boolean,
)

/**
 * The tile for the daemon's cached [snapshot] (null when no daemon answered). Lit while automatic repair is on;
 * a tap toggles it only when this app can drive the daemon and the SIM pair is confirmed.
 */
fun tileModel(
    snapshot: DaemonSnapshot?,
    versionMatches: Boolean,
): TileModel {
    if (snapshot == null) return TileModel(TileState.UNAVAILABLE, R.string.surface_tile_not_running, toggles = false)
    val state = if (snapshot.watchdogEnabled) TileState.ACTIVE else TileState.INACTIVE
    if (!versionMatches || !(snapshot.supportsRecovery && snapshot.supportsObservation)) {
        return TileModel(state, R.string.surface_tile_attention, toggles = false)
    }
    val calling =
        snapshot.subs.firstOrNull { it.subId == snapshot.confirmedCallingSubId }
            ?: return TileModel(state, R.string.issue_action_confirm_sims, toggles = false)
    val subtitle = if (calling.backupCallingReady()) R.string.surface_tile_ready else R.string.surface_tile_attention
    return TileModel(state, subtitle, toggles = true)
}
