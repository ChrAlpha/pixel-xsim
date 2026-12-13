package dev.chralpha.pixelxsim.daemon

import android.os.Process
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealAction
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine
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
    private val userId: Int = 0,
    private val uidAuthorizer: (Int) -> Boolean = { it == expectedAppUid || it == Process.SHELL_UID || it == 0 },
    private val onShutdown: () -> Unit = {},
) {
    private val lock = Any()
    private val events = ArrayDeque<HealEvent>()
    private val running = AtomicBoolean(false)

    @Volatile private var watchdogEnabled = true

    @Volatile private var health = WatchdogHealth.IDLE
    private var watchdog: Thread? = null

    private fun auth(uid: Int) {
        if (!uidAuthorizer(uid)) throw SecurityException("Unauthorized daemon caller")
    }

    fun isWatchdogEnabled(uid: Int) = watchdogEnabled.also { auth(uid) }

    fun setWatchdogEnabled(
        uid: Int,
        enabled: Boolean,
    ) {
        auth(uid)
        watchdogEnabled = enabled
    }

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
        events.addLast(HealEvent(nowMsFn(), op, subId, detail, ok, error))
        while (events.size >
            80
        ) {
            events.removeFirst()
        }
    }

    private fun snapshot(): DaemonSnapshot {
        val defaultId = backend.getDefaultDataSubId()
        val subs =
            backend.getActiveSubs().map { meta ->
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
                        iwlan[sim.subId] ?: IwlanSubState(sim.subId, false, false),
                )
            }
        val exclusions = backend.getGoogleVpnExclusionList(userId)
        return DaemonSnapshot(
            nowMsFn(),
            1,
            Process.myPid(),
            Process.myUid(),
            0L,
            watchdogEnabled,
            defaultId,
            connectivity.defaultNetwork,
            subsWithIwlan,
            connectivity.vpns,
            CarrierConfigSpec.IWLAN_PACKAGE in exclusions,
            exclusions,
            watchdogHealth = health,
        )
    }

    fun getStatusJson(uid: Int): String {
        auth(uid)
        return StatusJsonCodec.encodeSnapshot(snapshot())
    }

    fun runFixAll(uid: Int): String {
        auth(uid)
        synchronized(lock) {
            tick()
            return getRecentEventsJson(uid)
        }
    }

    fun runKickIwlan(uid: Int): String {
        auth(uid)
        synchronized(lock) {
            kick(backend.getActiveSubs().map { it.subId })
            return getRecentEventsJson(uid)
        }
    }

    fun setIwlanVpnExcluded(
        uid: Int,
        excluded: Boolean,
    ): String {
        auth(uid)
        synchronized(lock) {
            val current = backend.getGoogleVpnExclusionList(userId).toMutableSet()
            if (excluded) {
                current +=
                    CarrierConfigSpec.IWLAN_PACKAGE
            } else {
                current -= CarrierConfigSpec.IWLAN_PACKAGE
            }
            val ok = backend.setGoogleVpnExclusionList(userId, current.toList())
            event("vpn_exclusion", detail = "excluded=$excluded", ok = ok)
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
            runCatching {
                backend.setAutoDataSwitchEnabled(subId, autoDataSwitch)
                backend.setCrossSimCallingEnabled(subId, crossSim)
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
        val snap = snapshot()
        val evaluation = stateMachine.evaluate(snap, nowMsFn())
        health = evaluation.health
        evaluation.actions.forEach { action ->
            when (action) {
                is HealAction.ApplyCarrierConfig -> {
                    val success = broker.applyCarrierConfig(action.subId, action.overrides).isSuccess
                    sleepFn(1500)
                    val live = backend.readCarrierConfigBooleans(action.subId, action.overrides.keys)
                    val stuck =
                        action.overrides.any { (k, v) ->
                            live[k] !=
                                v
                        }
                    ; stateMachine.recordConfigApplyResult(action.subId, success && !stuck, nowMsFn())
                    event(
                        "carrier_config",
                        action.subId,
                        ok =
                            success && !stuck,
                    )
                }
                is HealAction.EnableSwitches ->
                    runCatching {
                        if (action.enableAutoDataSwitch) backend.setAutoDataSwitchEnabled(action.subId, true)
                        if (action.enableCrossSim) backend.setCrossSimCallingEnabled(action.subId, true)
                    }.onSuccess {
                        event("enable_switches", action.subId)
                    }.onFailure { event("enable_switches", action.subId, ok = false, error = it.message) }
                HealAction.ExcludeIwlanFromGoogleVpn -> {
                    val list = backend.getGoogleVpnExclusionList(userId).toMutableSet()
                    list +=
                        CarrierConfigSpec.IWLAN_PACKAGE
                    backend.setGoogleVpnExclusionList(userId, list.toList())
                    sleepFn(1000)
                    kick(backend.getActiveSubs().map { it.subId })
                }
                is HealAction.KickCrossSim -> kick(action.subIds)
            }
        }
    }

    private fun kick(ids: List<Int>) {
        try {
            ids.forEach { backend.setCrossSimCallingEnabled(it, false) }
            sleepFn(2000)
        } finally {
            ids.forEach { runCatching { backend.setCrossSimCallingEnabled(it, true) } }
        }
        stateMachine.recordKickExecuted(nowMsFn())
        event("kick_cross_sim", detail = ids.joinToString())
    }

    fun startWatchdog() {
        if (!running.compareAndSet(false, true)) return
        watchdog =
            Thread({
                sleepFn(1000)
                while (running.get()) {
                    if (watchdogEnabled) runCatching { synchronized(lock) { tick() } }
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
        running.set(false)
        watchdog?.interrupt()
        onShutdown()
    }
}
