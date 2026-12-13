package dev.chralpha.pixelxsim.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class ImsTech(
    val code: Int,
) {
    UNKNOWN(-1),
    LTE(0),
    WIFI(1),
    CROSS_SIM(2),
    NR(3),
    THREE_G(4),
    ;

    companion object {
        fun fromCode(code: Int): ImsTech = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

@Serializable
data class IwlanSubState(
    val subId: Int,
    val networkConnected: Boolean,
    val epdgConnected: Boolean,
    val ikeNetwork: String? = null,
)

@Serializable
data class VpnNetworkInfo(
    val ownerUid: Int,
    val ownerPackage: String,
    val coversUid1000: Boolean,
)

@Serializable
data class SimStatus(
    val subId: Int,
    val slotIndex: Int,
    val displayName: String,
    val isDefaultData: Boolean,
    val missingCarrierConfigKeys: List<String> = emptyList(),
    val forceHomeNetwork: Boolean? = null,
    val crossSimAvailable: Boolean? = null,
    val autoDataSwitchEnabled: Boolean? = null,
    val crossSimEnabled: Boolean? = null,
    val imsRegistered: Boolean? = null,
    val imsTechCode: Int = -1,
    val iwlan: IwlanSubState? = null,
    val error: String? = null,
)

@Serializable
data class HealEvent(
    val timestampMs: Long,
    val op: String,
    val subId: Int? = null,
    val detail: String = "",
    val ok: Boolean = true,
    val error: String? = null,
)

@Serializable
enum class WatchdogHealth { IDLE, HEALTHY, DEGRADED, BLOCKED_BY_VPN, RECOVERING }

@Serializable
data class DaemonSnapshot(
    val timestampMs: Long,
    val daemonVersionCode: Int,
    val daemonPid: Int,
    val daemonUid: Int,
    val daemonStartTimeMs: Long,
    val watchdogEnabled: Boolean,
    val defaultDataSubId: Int,
    val defaultNetwork: String? = null,
    val subs: List<SimStatus> = emptyList(),
    val vpns: List<VpnNetworkInfo> = emptyList(),
    val vpnByGoogleExcludesIwlan: Boolean? = null,
    val vpnExclusionList: List<String> = emptyList(),
    val vpnExclusionError: String? = null,
    val watchdogHealth: WatchdogHealth = WatchdogHealth.IDLE,
    val consecutiveDegradedTicks: Int = 0,
    val nextKickAllowedAtMs: Long = 0L,
    val totalRecoveries: Int = 0,
    val supportsRecovery: Boolean = false,
    val confirmedCallingSubId: Int? = null,
    val managedCarrierRoles: Map<Int, Boolean> = emptyMap(),
    val error: String? = null,
)

object StatusJsonCodec {
    private val json =
        Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

    fun encodeSnapshot(snapshot: DaemonSnapshot): String = json.encodeToString(snapshot)

    fun decodeSnapshot(value: String): DaemonSnapshot = json.decodeFromString(value)

    fun encodeEvents(events: List<HealEvent>): String = json.encodeToString(events)

    fun decodeEvents(value: String): List<HealEvent> = json.decodeFromString(value)
}
