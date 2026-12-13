package dev.chralpha.pixelxsim.daemon

import android.os.Process
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealAction
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine
import dev.chralpha.pixelxsim.core.model.Setting
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import dev.chralpha.pixelxsim.core.model.parseConnectivityDump
import dev.chralpha.pixelxsim.core.model.parseIwlanDump
import java.util.concurrent.atomic.AtomicBoolean

class XsimDaemonEngine(
    private val backend: TelephonyBackend,
    private val broker: ConfigBroker,
    private val stateMachine: SelfHealStateMachine = SelfHealStateMachine(),
    private val sleepFn: (Long) -> Unit = { Thread.sleep(it) },
    private val nowMsFn: () -> Long = System::currentTimeMillis,
    private val expectedAppUid: Int,
    store: ControlStore,
    private val packageUid: () -> Int = { expectedAppUid },
    private val userId: Int = 0,
    private val versionCode: Int = 1,
    private val startTimeMs: Long = nowMsFn(),
    private val uidAuthorizer: (Int) -> Boolean = { it == expectedAppUid || it == Process.SHELL_UID || it == 0 },
    private val onShutdown: () -> Unit = {},
) {
    private val lock = Any()
    private val events = ArrayDeque<HealEvent>()
    private val running = AtomicBoolean(false)

    private val config =
        Configuration(backend, userId, store) {
            stateMachine.resetPair()
            health = WatchdogHealth.IDLE
            consecutiveDegradedTicks = 0
            nextKickAllowedAtMs = 0
        }
    private val watchdogEnabled get() = config.state.automatic

    @Volatile private var health = WatchdogHealth.IDLE
    private var watchdog: Thread? = null
    private var consecutiveDegradedTicks = 0
    private var nextKickAllowedAtMs = 0L
    private var totalRecoveries = 0

    private fun auth(uid: Int) {
        if (!uidAuthorizer(uid)) throw SecurityException("Unauthorized daemon caller")
    }

    fun isWatchdogEnabled(uid: Int) = synchronized(lock) { watchdogEnabled.also { auth(uid) } }

    fun setWatchdogEnabled(
        uid: Int,
        enabled: Boolean,
    ) {
        auth(uid)
        synchronized(lock) {
            if (enabled) config.requirePair()
            config.save(config.state.copy(automatic = enabled))
            if (!enabled) health = WatchdogHealth.IDLE
        }
    }

    fun confirmPair(
        uid: Int,
        data: Int,
        calling: Int,
    ) {
        auth(uid)
        synchronized(lock) {
            config.confirm(data, calling)
        }
    }

    fun restoreChanges(uid: Int): String =
        synchronized(lock) {
            setWatchdogEnabled(uid, false)
            config.validate()
            val results = mutableListOf<HealEvent>()
            for (entry in config.state.changes) {
                results += outcome("restore_${entry.setting}", entry.subId) { config.restore(entry) }
            }
            if (results.isEmpty()) {
                results += event("restore", detail = "No recorded switch or VPN changes. Earlier values are unknown.")
            }
            for ((id, data) in config.state.roles) {
                results +=
                    event(
                        "carrier_config",
                        id,
                        "Separate reset required for ${if (data) "data" else "calling"} overrides",
                        false,
                    )
            }
            StatusJsonCodec.encodeEvents(results)
        }

    fun resetCarrierConfig(
        uid: Int,
        subId: Int,
    ): String =
        synchronized(lock) {
            setWatchdogEnabled(uid, false)
            val result =
                outcome("reset_carrier", subId) {
                    config.requireActive(subId)
                    // CarrierConfigManager can swallow RemoteException. Require a direct loader acknowledgement.
                    backend.overrideCarrierConfigDirect(subId, null)
                    sleepFn(1500)
                    val keys =
                        CarrierConfigSpec.DATA_SIM_REQUIRED_BOOLEANS.keys +
                            CarrierConfigSpec.CALLING_SIM_REQUIRED_BOOLEANS.keys
                    val live = backend.readCarrierConfigBooleans(subId, keys)
                    check(live.values.any { it != null }) { "Readback unavailable" }
                    config.save(config.state.copy(roles = config.state.roles - subId))
                    "Reset requested. Effective values: $live"
                }
            StatusJsonCodec.encodeEvents(listOf(result))
        }

    private fun outcome(
        op: String,
        id: Int?,
        action: () -> String,
    ): HealEvent =
        runCatching(action).fold(
            onSuccess = { event(op, id, it) },
            onFailure = { event(op, id, ok = false, error = it.message ?: it.javaClass.simpleName) },
        )

    fun getRecentEventsJson(uid: Int): String {
        auth(uid)
        return StatusJsonCodec.encodeEvents(synchronized(events) { events.toList() })
    }

    private fun event(
        op: String,
        subId: Int? = null,
        detail: String = "",
        ok: Boolean = true,
        error: String? = null,
    ) = synchronized(events) {
        val result = HealEvent(nowMsFn(), op, subId, detail, ok, error)
        events.addLast(result)
        while (events.size > 80) events.removeFirst()
        result
    }

    private fun snapshot(): DaemonSnapshot {
        val defaultId = backend.getDefaultDataSubId()
        val active = backend.getActiveSubs()
        val pair = config.validate(defaultId, active)
        val subs =
            active.map { meta ->
                val data = meta.subId == defaultId
                val required = CarrierConfigSpec.requiredBooleansForRole(data)
                val values = backend.readCarrierConfigBooleans(meta.subId, required.keys)
                SimStatus(
                    meta.subId,
                    meta.slotIndex,
                    meta.displayName,
                    data,
                    CarrierConfigSpec.computeMissingOverrides(values, required).keys.toList(),
                    values["force_home_network_bool"],
                    values["carrier_cross_sim_ims_available_bool"],
                    backend.isAutoDataSwitchEnabled(meta.subId),
                    backend.isCrossSimCallingEnabled(meta.subId),
                    backend.isImsRegistered(meta.subId),
                    backend.getImsRegTechnology(meta.subId),
                )
            }
        val connectivity = parseConnectivityDump(backend.readConnectivityDump()) { backend.resolvePackageForUid(it) }
        val iwlan = parseIwlanDump(backend.readIwlanDump())
        val subsWithIwlan =
            subs.map { sim ->
                sim.copy(
                    iwlan =
                        iwlan[sim.subId],
                )
            }
        val exclusions = backend.getGoogleVpnExclusionList(userId)
        return DaemonSnapshot(
            nowMsFn(),
            versionCode,
            Process.myPid(),
            Process.myUid(),
            startTimeMs,
            watchdogEnabled,
            defaultId,
            connectivity.defaultNetwork,
            subsWithIwlan,
            connectivity.vpns,
            exclusions.getOrNull()?.let { CarrierConfigSpec.IWLAN_PACKAGE in it },
            exclusions.getOrDefault(emptyList()),
            vpnExclusionError = exclusions.exceptionOrNull()?.message,
            consecutiveDegradedTicks = consecutiveDegradedTicks,
            nextKickAllowedAtMs = nextKickAllowedAtMs,
            totalRecoveries = totalRecoveries,
            watchdogHealth = if (pair == null) WatchdogHealth.IDLE else health,
            supportsRecovery = true,
            confirmedCallingSubId = pair?.calling,
            managedCarrierRoles = config.state.roles,
            detailObservedAtMs = nowMsFn(),
            supportsObservation = true,
        )
    }

    fun getStatusJson(uid: Int): String {
        auth(uid)
        return synchronized(lock) { StatusJsonCodec.encodeSnapshot(snapshot()) }
    }

    fun refreshStatus(uid: Int): String = getStatusJson(uid)

    fun getTimelineJson(
        uid: Int,
        sinceMs: Long,
    ): String {
        auth(uid)
        return StatusJsonCodec.encodeTimeline(emptyList())
    }

    fun runFixAll(uid: Int): String {
        auth(uid)
        synchronized(lock) {
            stateMachine.resetRetryBudgets()
            tick()
            return getRecentEventsJson(uid)
        }
    }

    fun runKickIwlan(uid: Int): String {
        auth(uid)
        synchronized(lock) {
            val ids = listOf(config.requirePair().calling)
            runCatching { kick(ids) }.onFailure {
                event("kick_cross_sim", detail = ids.joinToString(), ok = false, error = it.message)
            }
            return getRecentEventsJson(uid)
        }
    }

    fun setIwlanVpnExcluded(
        uid: Int,
        excluded: Boolean,
    ): String {
        auth(uid)
        synchronized(lock) {
            config.requirePair()
            outcome("vpn_exclusion", null) {
                config.change(Setting.IWLAN_EXCLUSION, null, excluded)
                "excluded=$excluded"
            }
            return getRecentEventsJson(uid)
        }
    }

    fun setSubSwitches(
        uid: Int,
        subId: Int,
        autoDataSwitch: Boolean,
        crossSim: Boolean,
    ): String {
        auth(uid)
        synchronized(lock) {
            require(config.requirePair().calling == subId) { "Not the confirmed calling SIM" }
            runCatching {
                config.change(Setting.AUTO_DATA, subId, autoDataSwitch)
                config.change(Setting.CROSS_SIM, subId, crossSim)
            }.onSuccess {
                event(
                    "set_switches",
                    subId,
                )
            }.onFailure { event("set_switches", subId, ok = false, error = it.message) }
            return getRecentEventsJson(uid)
        }
    }

    private fun tick() {
        val pair = config.requirePair()
        val current = snapshot()
        check(current.confirmedCallingSubId == pair.calling) { "SIMs changed" }
        val snap = current.copy(subs = current.subs.filter { it.isDefaultData || it.subId == pair.calling })
        val evaluation = stateMachine.evaluate(snap, nowMsFn())
        health = evaluation.health
        consecutiveDegradedTicks = evaluation.consecutiveDegradedTicks
        nextKickAllowedAtMs = evaluation.nextKickAllowedAtMs
        evaluation.actions.forEach { action ->
            check(config.requirePair() == pair)
            when (action) {
                is HealAction.ApplyCarrierConfig -> {
                    val role = action.subId == pair.data
                    config.save(config.state.copy(roles = config.state.roles + (action.subId to role)))
                    val success = broker.applyCarrierConfig(action.subId, action.overrides).isSuccess
                    sleepFn(1500)
                    val live = backend.readCarrierConfigBooleans(action.subId, action.overrides.keys)
                    val stuck =
                        action.overrides.any { (k, v) ->
                            live[k] !=
                                v
                        }
                    stateMachine.recordConfigApplyResult(
                        action.subId,
                        success && !stuck,
                        nowMsFn(),
                        snap.subs.first { it.subId == action.subId }.isDefaultData,
                    )
                    if (success && !stuck) totalRecoveries++
                    event(
                        "carrier_config",
                        action.subId,
                        ok =
                            success && !stuck,
                    )
                }
                is HealAction.EnableSwitches ->
                    runCatching {
                        if (action.enableAutoDataSwitch) config.change(Setting.AUTO_DATA, action.subId, true)
                        if (action.enableCrossSim) config.change(Setting.CROSS_SIM, action.subId, true)
                    }.onSuccess {
                        totalRecoveries++
                        event("enable_switches", action.subId)
                    }.onFailure { event("enable_switches", action.subId, ok = false, error = it.message) }
                HealAction.ExcludeIwlanFromGoogleVpn -> {
                    val result =
                        outcome("vpn_exclusion", null) {
                            config.change(Setting.IWLAN_EXCLUSION, null, true)
                            "excluded=true"
                        }
                    if (result.ok) totalRecoveries++
                }
                is HealAction.KickCrossSim ->
                    runCatching { kick(action.subIds) }.onFailure {
                        event("kick_cross_sim", detail = action.subIds.joinToString(), ok = false, error = it.message)
                    }
            }
        }
    }

    private fun kick(ids: List<Int>) {
        if (ids.isEmpty()) return
        var primaryError: Throwable? = null
        try {
            ids.forEach { config.change(Setting.CROSS_SIM, it, false, pulse = true) }
            sleepFn(2000)
        } catch (error: Throwable) {
            primaryError = error
            throw error
        } finally {
            val restored = ids.map { runCatching { config.change(Setting.CROSS_SIM, it, true, pulse = true) } }
            val restoreFailure = restored.firstNotNullOfOrNull { it.exceptionOrNull() }
            if (restoreFailure != null) {
                if (primaryError != null) primaryError.addSuppressed(restoreFailure) else throw restoreFailure
            }
        }
        stateMachine.recordKickExecuted(nowMsFn())
        nextKickAllowedAtMs = stateMachine.nextKickAllowedAtMs
        totalRecoveries++
        event("kick_cross_sim", detail = ids.joinToString())
    }

    // A package update may briefly make the app unavailable. Require two absent observations.
    private var missing = false

    internal fun poll() =
        synchronized(lock) {
            val uid = packageUid()
            if (uid == expectedAppUid) {
                missing = false
                if (config.state.pair != null && config.validate() != null && watchdogEnabled) tick()
            } else if (missing || uid >= 0) {
                if (uid < 0) {
                    for (entry in config.state.changes) runCatching { config.restore(entry, removed = true) }
                }
                running.set(false)
                onShutdown()
            } else {
                missing = true
            }
        }

    fun startWatchdog() {
        if (!running.compareAndSet(false, true)) return
        watchdog =
            Thread({
                sleepFn(1000)
                while (running.get()) {
                    runCatching { poll() }.onFailure { event("watchdog", ok = false, error = it.message) }
                    if (!running.get()) break
                    sleepFn(
                        if (health in
                            listOf(WatchdogHealth.DEGRADED, WatchdogHealth.RECOVERING)
                        ) {
                            15_000
                        } else {
                            30_000
                        },
                    )
                }
            }, "xsim-watchdog").apply {
                isDaemon =
                    true
                ; start()
            }
    }

    fun shutdown(uid: Int) {
        auth(uid)
        synchronized(lock) {
            running.set(false)
            watchdog?.interrupt()
            onShutdown()
        }
    }
}
