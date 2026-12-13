package dev.chralpha.pixelxsim.core.model

sealed class HealAction {
    data class ApplyCarrierConfig(
        val subId: Int,
        val overrides: Map<String, Boolean>,
    ) : HealAction()

    data class EnableSwitches(
        val subId: Int,
        val enableAutoDataSwitch: Boolean,
        val enableCrossSim: Boolean,
    ) : HealAction()

    data object ExcludeIwlanFromGoogleVpn : HealAction()

    data class KickCrossSim(
        val subIds: List<Int>,
        val reason: String,
    ) : HealAction()
}

data class EvaluationResult(
    val actions: List<HealAction>,
    val health: WatchdogHealth,
    val consecutiveDegradedTicks: Int,
    val nextKickAllowedAtMs: Long,
)

class SelfHealStateMachine(
    val configMaxRetries: Int = 3,
    val configRetryCooldownMs: Long = 30_000L,
    val kickDebounceTicks: Int = 2,
    val initialKickBackoffMs: Long = 30_000L,
    val maxKickBackoffMs: Long = 300_000L,
) {
    private val configFailures = mutableMapOf<Int, Int>()
    private val nextConfigRetryAtMs = mutableMapOf<Int, Long>()
    private var wasVpnBlockingUid1000 = false
    private var consecutiveDegradedTicks = 0
    private var nextKickAllowedAtMs = 0L
    private var currentKickBackoffMs = initialKickBackoffMs

    init {
        require(configMaxRetries > 0 && configRetryCooldownMs >= 0)
        require(kickDebounceTicks > 0 && initialKickBackoffMs > 0 && maxKickBackoffMs >= initialKickBackoffMs)
    }

    fun evaluate(
        snapshot: DaemonSnapshot,
        nowMs: Long,
    ): EvaluationResult {
        val actions = mutableListOf<HealAction>()

        fun result(health: WatchdogHealth): EvaluationResult =
            EvaluationResult(actions.toList(), health, consecutiveDegradedTicks, nextKickAllowedAtMs)
        val calling = snapshot.subs.filter { !it.isDefaultData }
        if (snapshot.subs.size < 2 || calling.isEmpty() || snapshot.subs.none { it.isDefaultData }) {
            consecutiveDegradedTicks = 0
            wasVpnBlockingUid1000 = false
            return result(WatchdogHealth.IDLE)
        }
        for (sim in snapshot.subs) {
            if (sim.missingCarrierConfigKeys.isEmpty()) {
                configFailures.remove(sim.subId)
                nextConfigRetryAtMs.remove(sim.subId)
            } else if ((configFailures[sim.subId] ?: 0) < configMaxRetries &&
                nowMs >= (nextConfigRetryAtMs[sim.subId] ?: 0L)
            ) {
                val required = CarrierConfigSpec.requiredBooleansForRole(sim.isDefaultData)
                val overrides = required.filterKeys { it in sim.missingCarrierConfigKeys }
                if (overrides.isNotEmpty()) actions += HealAction.ApplyCarrierConfig(sim.subId, overrides)
            }
        }
        for (sim in calling) {
            if (sim.autoDataSwitchEnabled == false || sim.crossSimEnabled == false) {
                actions +=
                    HealAction.EnableSwitches(
                        sim.subId,
                        sim.autoDataSwitchEnabled == false,
                        sim.crossSimEnabled == false,
                    )
            }
        }
        val covering = snapshot.vpns.filter { it.coversUid1000 }
        if (covering.any { it.ownerPackage == CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE } &&
            snapshot.vpnByGoogleExcludesIwlan == false
        ) {
            actions += HealAction.ExcludeIwlanFromGoogleVpn
        }
        val vpnBlocking =
            covering.any {
                it.ownerPackage != CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE || snapshot.vpnByGoogleExcludesIwlan != true
            }
        val vpnJustUnblocked = wasVpnBlockingUid1000 && !vpnBlocking
        wasVpnBlockingUid1000 = vpnBlocking
        if (vpnBlocking) return result(WatchdogHealth.BLOCKED_BY_VPN)
        val unhealthy = calling.filter { it.imsRegistered != true }.map { it.subId }
        if (unhealthy.isEmpty()) {
            consecutiveDegradedTicks = 0
            currentKickBackoffMs = initialKickBackoffMs
            return result(WatchdogHealth.HEALTHY)
        }
        if (!vpnJustUnblocked) consecutiveDegradedTicks++
        if ((vpnJustUnblocked || consecutiveDegradedTicks >= kickDebounceTicks) && nowMs >= nextKickAllowedAtMs) {
            actions += HealAction.KickCrossSim(unhealthy, if (vpnJustUnblocked) "vpn_unblocked" else "ims_unregistered")
        }
        return result(if (actions.isEmpty()) WatchdogHealth.DEGRADED else WatchdogHealth.RECOVERING)
    }

    fun recordConfigApplyResult(
        subId: Int,
        success: Boolean,
        nowMs: Long,
    ) {
        if (success) {
            configFailures.remove(subId)
            nextConfigRetryAtMs.remove(subId)
        } else {
            configFailures[subId] = (configFailures[subId] ?: 0) + 1
            nextConfigRetryAtMs[subId] = nowMs + configRetryCooldownMs
        }
    }

    fun recordKickExecuted(nowMs: Long) {
        nextKickAllowedAtMs = nowMs + currentKickBackoffMs
        currentKickBackoffMs =
            if (currentKickBackoffMs > maxKickBackoffMs / 2) {
                maxKickBackoffMs
            } else {
                currentKickBackoffMs * 2
            }
    }
}
