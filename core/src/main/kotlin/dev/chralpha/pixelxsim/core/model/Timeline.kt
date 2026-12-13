package dev.chralpha.pixelxsim.core.model

import kotlinx.serialization.Serializable

/** Maximum timeline entries kept by the daemon (and mirrored by the app). */
const val TIMELINE_CAPACITY = 2_000

/** The facts the timeline tracks. A new entry is recorded only when this value changes. */
@Serializable
data class Observation(
    val dataSubId: Int,
    /** Confirmed calling SIM; null while no pair is confirmed. */
    val callingSubId: Int? = null,
    /** Null while no pair is confirmed. */
    val callingReady: Boolean? = null,
    val callingImsTech: Int = ImsTech.UNKNOWN.code,
    val epdgConnected: Boolean? = null,
    val dataRoaming: Boolean? = null,
    val vpnBlocksIwlan: Boolean = false,
    val health: WatchdogHealth = WatchdogHealth.IDLE,
    val automatic: Boolean = false,
)

@Serializable
data class TimelineEntry(
    val atMs: Long,
    val observation: Observation,
)

fun DaemonSnapshot.toObservation(): Observation {
    val calling = subs.firstOrNull { it.subId == confirmedCallingSubId }
    val data = subs.firstOrNull { it.subId == defaultDataSubId }
    return Observation(
        dataSubId = defaultDataSubId,
        callingSubId = calling?.subId,
        callingReady = calling?.backupCallingReady(),
        callingImsTech = calling?.imsTechCode ?: ImsTech.UNKNOWN.code,
        epdgConnected = calling?.iwlan?.epdgConnected,
        dataRoaming = data?.roaming,
        vpnBlocksIwlan = vpns.any { it.coversUid1000 },
        health = watchdogHealth,
        automatic = watchdogEnabled,
    )
}

/** Sent by the daemon to the app when backup calling on the confirmed calling SIM degrades or recovers. */
@Serializable
data class StatusAlert(
    val kind: Kind,
    val subId: Int,
    val simName: String,
    val atMs: Long,
    val imsTech: Int = ImsTech.UNKNOWN.code,
) {
    @Serializable
    enum class Kind { DEGRADED, RECOVERED }
}
