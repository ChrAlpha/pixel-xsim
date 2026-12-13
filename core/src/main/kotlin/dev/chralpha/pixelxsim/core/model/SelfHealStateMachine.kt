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
    val configExhaustedCooldownMs: Long = 600_000L,
    val kickDebounceTicks: Int = 2,
    val initialKickBackoffMs: Long = 30_000L,
    val maxKickBackoffMs: Long = 300_000L,
) {
    private val lastAppliedIsDefaultData = mutableMapOf<Int, Boolean>()
    private val configFailures = mutableMapOf<Int, Int>()
    private val nextConfigRetryAtMs = mutableMapOf<Int, Long>()
    private var wasVpnBlockingUid1000 = false
    private var consecutiveDegradedTicks = 0
    var nextKickAllowedAtMs = 0L
        private set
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
            val roleConfirmed = lastAppliedIsDefaultData[sim.subId] == sim.isDefaultData
            if (sim.missingCarrierConfigKeys.isEmpty() && roleConfirmed) {
                configFailures.remove(sim.subId)
                nextConfigRetryAtMs.remove(sim.subId)
            } else if (nowMs >= (nextConfigRetryAtMs[sim.subId] ?: 0L)) {
                if ((configFailures[sim.subId] ?: 0) >= configMaxRetries) configFailures[sim.subId] = 0
                actions +=
                    HealAction.ApplyCarrierConfig(
                        sim.subId,
                        CarrierConfigSpec.requiredBooleansForRole(sim.isDefaultData),
                    )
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
        val vpnBlocking = covering.isNotEmpty()
        val vpnJustUnblocked = wasVpnBlockingUid1000 && !vpnBlocking
        wasVpnBlockingUid1000 = vpnBlocking
        if (vpnBlocking) return result(WatchdogHealth.BLOCKED_BY_VPN)
        if (vpnJustUnblocked) {
            consecutiveDegradedTicks = 0
            actions += HealAction.KickCrossSim(calling.map { it.subId }, "vpn_unblocked")
            return result(WatchdogHealth.RECOVERING)
        }
        val unhealthy =
            calling
                .filter { sim ->
                    sim.imsRegistered != true ||
                        when (ImsTech.fromCode(sim.imsTechCode)) {
                            ImsTech.WIFI, ImsTech.CROSS_SIM -> sim.iwlan?.epdgConnected == false
                            ImsTech.LTE, ImsTech.NR, ImsTech.THREE_G -> false
                            ImsTech.UNKNOWN -> true
                        }
                }.map { it.subId }
        if (unhealthy.isEmpty()) {
            consecutiveDegradedTicks = 0
            currentKickBackoffMs = initialKickBackoffMs
            return result(WatchdogHealth.HEALTHY)
        }
        consecutiveDegradedTicks++
        if (consecutiveDegradedTicks >= kickDebounceTicks && nowMs >= nextKickAllowedAtMs) {
            actions += HealAction.KickCrossSim(unhealthy, "ims_unregistered")
        }
        return result(if (actions.isEmpty()) WatchdogHealth.DEGRADED else WatchdogHealth.RECOVERING)
    }

    fun recordConfigApplyResult(
        subId: Int,
        success: Boolean,
        nowMs: Long,
        isDefaultData: Boolean,
    ) {
        if (success) {
            lastAppliedIsDefaultData[subId] = isDefaultData
            configFailures.remove(subId)
            nextConfigRetryAtMs.remove(subId)
        } else {
            configFailures[subId] = (configFailures[subId] ?: 0) + 1
            nextConfigRetryAtMs[subId] = nowMs +
                if (configFailures.getValue(subId) >= configMaxRetries) {
                    configExhaustedCooldownMs
                } else {
                    configRetryCooldownMs
                }
        }
    }

    fun resetPair() {
        resetRetryBudgets()
        lastAppliedIsDefaultData.clear()
        wasVpnBlockingUid1000 = false
        consecutiveDegradedTicks = 0
        nextKickAllowedAtMs = 0
        currentKickBackoffMs = initialKickBackoffMs
    }

    fun resetRetryBudgets() {
        configFailures.clear()
        nextConfigRetryAtMs.clear()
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
