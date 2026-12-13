package dev.chralpha.pixelxsim.daemon

import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.StatusAlert
import dev.chralpha.pixelxsim.core.model.backupCallingReady

/**
 * Turns observations into backup-calling alerts for the confirmed calling SIM: one DEGRADED once it has not been
 * ready for [MIN_OBSERVATIONS] consecutive observations spanning at least [MIN_DURATION_MS], and one RECOVERED when
 * it is ready again after such an alert. Observations without a confirmed calling SIM interrupt the count but keep
 * an alerted episode open, so a later recovery still clears the alert.
 */
internal class CallingAlerts {
    private var notReadySinceMs: Long? = null
    private var notReadyCount = 0
    private var alerted = false

    fun next(snapshot: DaemonSnapshot): StatusAlert? {
        val calling = snapshot.subs.firstOrNull { it.subId == snapshot.confirmedCallingSubId }
        if (calling == null || calling.backupCallingReady()) {
            notReadySinceMs = null
            notReadyCount = 0
            if (calling == null || !alerted) return null
            alerted = false
            return alert(StatusAlert.Kind.RECOVERED, calling, snapshot.timestampMs)
        }
        val since = notReadySinceMs ?: snapshot.timestampMs.also { notReadySinceMs = it }
        notReadyCount++
        if (alerted || notReadyCount < MIN_OBSERVATIONS || snapshot.timestampMs - since < MIN_DURATION_MS) return null
        alerted = true
        return alert(StatusAlert.Kind.DEGRADED, calling, snapshot.timestampMs)
    }

    private fun alert(
        kind: StatusAlert.Kind,
        sim: SimStatus,
        atMs: Long,
    ) = StatusAlert(
        kind,
        sim.subId,
        sim.displayName,
        atMs,
        if (sim.imsRegistered == true) sim.imsTechCode else ImsTech.UNKNOWN.code,
    )

    companion object {
        const val MIN_OBSERVATIONS = 2
        const val MIN_DURATION_MS = 60_000L
    }
}
