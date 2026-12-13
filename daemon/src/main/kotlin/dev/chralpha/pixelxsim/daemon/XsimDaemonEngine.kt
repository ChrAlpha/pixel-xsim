package dev.chralpha.pixelxsim.daemon

import android.os.Process
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealAction
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine
import dev.chralpha.pixelxsim.core.model.Setting
import dev.chralpha.pixelxsim.core.model.SimPair
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.StatusAlert
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.core.model.TIMELINE_CAPACITY
import dev.chralpha.pixelxsim.core.model.TimelineEntry
import dev.chralpha.pixelxsim.core.model.VpnNetworkInfo
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import dev.chralpha.pixelxsim.core.model.parseConnectivityDump
import dev.chralpha.pixelxsim.core.model.parseIwlanDump
import dev.chralpha.pixelxsim.core.model.toObservation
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
    /** Delivers backup-calling alerts to the app; failures are ignored. */
    private val onAlert: (StatusAlert) -> Unit = {},
) {
    private val lock = Any()
    private val events = ArrayDeque<HealEvent>()
    private val timeline = ArrayDeque<TimelineEntry>()
    private val alerts = CallingAlerts()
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
    private var lastTickActed = false

    /** The latest observation; reads return it without probing. */
    @Volatile private var latest: DaemonSnapshot? = null
    private var detail: Detail? = null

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
            setAutomatic(enabled)
            refreshAfterAction(detail = false)
        }
    }

    private fun setAutomatic(enabled: Boolean) {
        if (enabled) config.requirePair()
        config.save(config.state.copy(automatic = enabled))
        if (!enabled) health = WatchdogHealth.IDLE
    }

    fun confirmPair(
        uid: Int,
        data: Int,
        calling: Int,
    ) {
        auth(uid)
        synchronized(lock) {
            config.confirm(data, calling)
            refreshAfterAction(detail = false)
        }
    }

    fun restoreChanges(uid: Int): String {
        auth(uid)
        return synchronized(lock) {
            setAutomatic(false)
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
            refreshAfterAction(detail = true)
            StatusJsonCodec.encodeEvents(results)
        }
    }

    fun resetCarrierConfig(
        uid: Int,
        subId: Int,
    ): String {
        auth(uid)
        return synchronized(lock) {
            setAutomatic(false)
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
            refreshAfterAction(detail = true)
            StatusJsonCodec.encodeEvents(listOf(result))
        }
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
        while (events.size > EVENT_CAPACITY) events.removeFirst()
        result
    }

    /** Light-probe facts that invalidate the last detail probe when they change. */
    private data class DetailKey(
        val defaultDataSubId: Int,
        val pair: SimPair?,
        val ims: List<Triple<Int, Boolean?, Int>>,
        val dataRoaming: Boolean?,
    )

    private data class SimDetail(
        val missingCarrierConfigKeys: List<String>,
        val forceHomeNetwork: Boolean?,
        val crossSimAvailable: Boolean?,
        val iwlan: IwlanSubState?,
    )

    /** What the expensive probe read: CarrierConfig, the iwlan and connectivity dumps, and the VPN exclusions. */
    private class Detail(
        val key: DetailKey,
        val atMs: Long,
        val sims: Map<Int, SimDetail>,
        val defaultNetwork: String?,
        val vpns: List<VpnNetworkInfo>,
        val exclusions: Result<List<String>>,
    )

    /**
     * Observes the device. The light probe (Binder calls only) always runs; the detail probe (forks and large
     * reads) runs when [detailRequested], when it has not run yet or is stale, when a light-probe key fact changed,
     * or while the confirmed calling SIM depends on iwlan. Otherwise the last detail is reused.
     */
    private fun observe(detailRequested: Boolean): DaemonSnapshot {
        val now = nowMsFn()
        val defaultId = backend.getDefaultDataSubId()
        val active = backend.getActiveSubs()
        val pair = config.validate(defaultId, active)
        val subs =
            active.map { meta ->
                val radio = backend.readRadioState(meta.subId)
                SimStatus(
                    meta.subId,
                    meta.slotIndex,
                    meta.displayName,
                    meta.subId == defaultId,
                    autoDataSwitchEnabled = backend.isAutoDataSwitchEnabled(meta.subId),
                    crossSimEnabled = backend.isCrossSimCallingEnabled(meta.subId),
                    imsRegistered = backend.isImsRegistered(meta.subId),
                    imsTechCode = backend.getImsRegTechnology(meta.subId),
                    operatorName = meta.carrierName,
                    roaming = radio.roaming,
                    dataNetworkType = radio.dataNetworkType,
                    voiceNetworkType = radio.voiceNetworkType,
                    signalLevel = radio.signalLevel,
                )
            }
        val key =
            DetailKey(
                defaultId,
                pair,
                subs.map { Triple(it.subId, it.imsRegistered, it.imsTechCode) },
                subs.firstOrNull { it.isDefaultData }?.roaming,
            )
        val calling = subs.firstOrNull { it.subId == pair?.calling }
        val previous = detail
        val current =
            if (detailRequested ||
                previous == null ||
                previous.key != key ||
                calling?.registeredOverCellular() == false ||
                now - previous.atMs >= DETAIL_MAX_AGE_MS
            ) {
                probeDetail(key, subs, now).also { detail = it }
            } else {
                previous
            }
        return withEngineState(
            DaemonSnapshot(
                now,
                versionCode,
                Process.myPid(),
                Process.myUid(),
                startTimeMs,
                watchdogEnabled,
                defaultId,
                current.defaultNetwork,
                subs.map { sim ->
                    val facts = current.sims[sim.subId] ?: return@map sim
                    sim.copy(
                        missingCarrierConfigKeys = facts.missingCarrierConfigKeys,
                        forceHomeNetwork = facts.forceHomeNetwork,
                        crossSimAvailable = facts.crossSimAvailable,
                        iwlan = facts.iwlan,
                    )
                },
                current.vpns,
                current.exclusions.getOrNull()?.let { CarrierConfigSpec.IWLAN_PACKAGE in it },
                current.exclusions.getOrDefault(emptyList()),
                vpnExclusionError = current.exclusions.exceptionOrNull()?.message,
                supportsRecovery = true,
                confirmedCallingSubId = pair?.calling,
                detailObservedAtMs = current.atMs,
                supportsObservation = true,
            ),
        )
    }

    /** Registered over a cellular technology, so readiness does not depend on iwlan or the ePDG tunnel. */
    private fun SimStatus.registeredOverCellular() =
        imsRegistered == true && ImsTech.fromCode(imsTechCode) in setOf(ImsTech.LTE, ImsTech.NR, ImsTech.THREE_G)

    private fun probeDetail(
        key: DetailKey,
        subs: List<SimStatus>,
        now: Long,
    ): Detail {
        val carrier =
            subs.associate { sim ->
                val required = CarrierConfigSpec.requiredBooleansForRole(sim.isDefaultData)
                val values = backend.readCarrierConfigBooleans(sim.subId, required.keys)
                sim.subId to
                    SimDetail(
                        CarrierConfigSpec.computeMissingOverrides(values, required).keys.toList(),
                        values["force_home_network_bool"],
                        values["carrier_cross_sim_ims_available_bool"],
                        iwlan = null,
                    )
            }
        val connectivity = parseConnectivityDump(backend.readConnectivityDump()) { backend.resolvePackageForUid(it) }
        val iwlan = parseIwlanDump(backend.readIwlanDump())
        return Detail(
            key,
            now,
            carrier.mapValues { (id, sim) -> sim.copy(iwlan = iwlan[id]) },
            connectivity.defaultNetwork,
            connectivity.vpns,
            backend.getGoogleVpnExclusionList(userId),
        )
    }

    /** Fills the fields the engine owns (repair state and history) with their current values. */
    private fun withEngineState(snapshot: DaemonSnapshot) =
        snapshot.copy(
            watchdogEnabled = watchdogEnabled,
            consecutiveDegradedTicks = consecutiveDegradedTicks,
            nextKickAllowedAtMs = nextKickAllowedAtMs,
            totalRecoveries = totalRecoveries,
            watchdogHealth = if (snapshot.confirmedCallingSubId == null) WatchdogHealth.IDLE else health,
            managedCarrierRoles = config.state.roles,
        )

    /** Makes [snapshot] the latest observation: caches it, records a timeline change and raises alerts. */
    private fun publish(snapshot: DaemonSnapshot): DaemonSnapshot {
        latest = snapshot
        val observation = snapshot.toObservation()
        synchronized(timeline) {
            val last = timeline.lastOrNull()
            if (last?.observation != observation) {
                // Readers resume after the last entry they saw, so entry times strictly increase.
                val atMs = if (last == null) snapshot.timestampMs else maxOf(snapshot.timestampMs, last.atMs + 1)
                timeline.addLast(TimelineEntry(atMs, observation))
                if (timeline.size > TIMELINE_CAPACITY) timeline.removeFirst()
            }
        }
        alerts.next(snapshot)?.let { alert -> runCatching { onAlert(alert) } }
        return snapshot
    }

    /**
     * Actions change what the snapshot reports, and the app reads the cache right after one. Best effort: when the
     * probe fails the action still stands and the watchdog loop observes again shortly.
     */
    private fun refreshAfterAction(detail: Boolean) {
        runCatching { publish(observe(detail)) }
    }

    fun getStatusJson(uid: Int): String {
        auth(uid)
        val snapshot = latest ?: synchronized(lock) { latest ?: publish(observe(detailRequested = false)) }
        return StatusJsonCodec.encodeSnapshot(snapshot)
    }

    fun refreshStatus(uid: Int): String {
        auth(uid)
        return StatusJsonCodec.encodeSnapshot(synchronized(lock) { publish(observe(detailRequested = true)) })
    }

    fun getTimelineJson(
        uid: Int,
        sinceMs: Long,
    ): String {
        auth(uid)
        return StatusJsonCodec.encodeTimeline(synchronized(timeline) { timeline.filter { it.atMs > sinceMs } })
    }

    fun runFixAll(uid: Int): String {
        auth(uid)
        synchronized(lock) {
            stateMachine.resetRetryBudgets()
            val snapshot = observe(detailRequested = true)
            try {
                tick(snapshot)
            } finally {
                publish(withEngineState(snapshot))
            }
            if (lastTickActed) refreshAfterAction(detail = true)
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
            refreshAfterAction(detail = false)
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
            refreshAfterAction(detail = true)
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
            refreshAfterAction(detail = false)
            return getRecentEventsJson(uid)
        }
    }

    /** Evaluates [current], an observation made under the same lock, and runs the repairs it calls for. */
    private fun tick(current: DaemonSnapshot) {
        val pair = checkNotNull(config.state.pair) { "Confirm the active SIM pair first" }
        val snap = current.copy(subs = current.subs.filter { it.isDefaultData || it.subId == pair.calling })
        val evaluation = stateMachine.evaluate(snap, nowMsFn())
        health = evaluation.health
        consecutiveDegradedTicks = evaluation.consecutiveDegradedTicks
        nextKickAllowedAtMs = evaluation.nextKickAllowedAtMs
        lastTickActed = evaluation.actions.isNotEmpty()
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
                observeAndRepair()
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

    /**
     * One watchdog iteration: always observe; repair only when automatic repair is on and the pair is valid. A due
     * repair re-reads the detail while the last tick acted or health is not yet confirmed.
     */
    private fun observeAndRepair() {
        val repairDue = watchdogEnabled && config.state.pair != null
        val snapshot = observe(repairDue && (lastTickActed || health != WatchdogHealth.HEALTHY))
        if (!watchdogEnabled || snapshot.confirmedCallingSubId == null) {
            publish(snapshot)
            return
        }
        try {
            tick(snapshot)
        } finally {
            publish(withEngineState(snapshot))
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
                    // The faster cadence serves automatic repair only; monitoring alone stays at 30 s.
                    val repairing =
                        synchronized(lock) {
                            watchdogEnabled && health in listOf(WatchdogHealth.DEGRADED, WatchdogHealth.RECOVERING)
                        }
                    sleepFn(if (repairing) 15_000 else 30_000)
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

    private companion object {
        const val EVENT_CAPACITY = 200
        const val DETAIL_MAX_AGE_MS = 15 * 60_000L
    }
}
