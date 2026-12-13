package dev.chralpha.pixelxsim.daemon

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XsimDaemonEngineTest {
    private class Fake :
        TelephonyBackend,
        ControlStore,
        ConfigBroker {
        var saved: String? = null
        var storeFailed = false
        var uid = 20000
        var stopped = false
        val auto = mutableMapOf<Int, Boolean>()

        override fun load() = saved

        override fun save(value: String) {
            check(!storeFailed)
            saved = value
        }

        override fun applyCarrierConfig(
            subId: Int,
            overrides: Map<String, Boolean>,
        ) = runCatching { overrideCarrierConfigDirect(subId, overrides) }

        var failClear = false

        val switches = mutableMapOf<Int, Boolean>()
        val switchCalls = mutableListOf<Pair<Int, Boolean>>()
        val config = mutableMapOf<Int, Map<String, Boolean>>()
        var defaultId = 1
        var subs = listOf(SubMeta(1, 0, "data"), SubMeta(2, 1, "calling"))
        var onSetCrossSim: (Int, Boolean) -> Unit = { _, _ -> }
        var exclusions: Result<List<String>> = Result.success(emptyList())
        var exclusionSucceeds = true
        var connectivity = ""
        var exclusionReads = 0
        var failExclusionReadAt = Int.MAX_VALUE

        override fun getDefaultDataSubId() = defaultId

        override fun getActiveSubs() = subs

        override fun readCarrierConfigBooleans(
            subId: Int,
            keys: Set<String>,
        ) = keys.associateWith { config[subId]?.get(it) ?: false }

        override fun isAutoDataSwitchEnabled(subId: Int) = auto[subId] ?: false

        override fun setAutoDataSwitchEnabled(
            subId: Int,
            enabled: Boolean,
        ) {
            auto[subId] = enabled
        }

        override fun isCrossSimCallingEnabled(subId: Int) = switches[subId] ?: false

        override fun setCrossSimCallingEnabled(
            subId: Int,
            enabled: Boolean,
        ) {
            onSetCrossSim(subId, enabled)
            switches[subId] = enabled
            switchCalls += subId to enabled
        }

        override fun isImsRegistered(subId: Int) = false

        override fun getImsRegTechnology(subId: Int) = -1

        override fun readIwlanDump() = ""

        override fun readConnectivityDump() = connectivity

        override fun resolvePackageForUid(uid: Int) =
            if (uid == 10234) CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE else "third.party"

        override fun getGoogleVpnExclusionList(userId: Int): Result<List<String>> {
            exclusionReads++
            return if (exclusionReads >=
                failExclusionReadAt
            ) {
                Result.failure(IllegalStateException("read failed"))
            } else {
                exclusions
            }
        }

        override fun setGoogleVpnExclusionList(
            userId: Int,
            packages: List<String>,
        ): Boolean {
            if (exclusionSucceeds) exclusions = Result.success(packages)
            return exclusionSucceeds
        }

        override fun overrideCarrierConfigDirect(
            subId: Int,
            overrides: Map<String, Boolean>?,
        ) {
            if (overrides == null) check(!failClear) { "clear failed" }
            if (overrides == null) config.remove(subId) else config[subId] = config[subId].orEmpty() + overrides
        }
    }

    @Test fun rejectsUnauthorizedUid() {
        val engine =
            XsimDaemonEngine(
                Fake(),
                ConfigBroker {
                    _,
                    _,
                    ->
                    Result.success(Unit)
                },
                expectedAppUid = 20000,
                store = Fake(),
            )
        assertTrue(runCatching { engine.getStatusJson(1234) }.exceptionOrNull() is SecurityException)
    }

    @Test fun kickRestoresSwitchWhenSleepFails() {
        val backend = Fake()
        val engine =
            XsimDaemonEngine(
                backend,
                ConfigBroker { _, _ -> Result.success(Unit) },
                expectedAppUid = 20000,
                store = backend,
                sleepFn = { throw InterruptedException("test") },
            )
        engine.confirmPair(20000, 1, 2)
        runCatching { engine.runKickIwlan(20000) }
        assertEquals(null, backend.switches[1])
        assertEquals(true, backend.switches[2])
    }

    @Test fun recordsEventsWithinBoundedHistory() {
        val backend = Fake()
        val engine =
            XsimDaemonEngine(
                backend,
                ConfigBroker { _, _ -> Result.success(Unit) },
                expectedAppUid = 20000,
                store = backend,
                stateMachine = SelfHealStateMachine(kickDebounceTicks = 1),
                sleepFn = {},
            )
        engine.confirmPair(20000, 1, 2)
        repeat(20) { engine.runKickIwlan(20000) }
        val json = engine.getRecentEventsJson(20000)
        assertTrue(json.startsWith("["))
        assertTrue(json.contains("kick_cross_sim"))
    }

    private fun engine(
        backend: Fake,
        confirm: Boolean = true,
    ) = XsimDaemonEngine(
        backend,
        backend,
        expectedAppUid = 20000,
        store = backend,
        sleepFn = {},
        nowMsFn = { 100L },
        versionCode = 42,
        startTimeMs = 50,
        packageUid = { backend.uid },
        onShutdown = { backend.stopped = true },
    ).also { if (confirm) it.confirmPair(20000, 1, 2) }

    @Test fun manualByDefaultAndOnlyConfirmedPairIsManaged() {
        val backend = Fake()
        backend.subs += SubMeta(3, 2, "other")
        val engine = engine(backend, false)
        engine.poll()
        assertTrue(backend.config.isEmpty())
        assertTrue(runCatching { engine.runFixAll(20000) }.isFailure)
        assertTrue(runCatching { engine.setWatchdogEnabled(20000, true) }.isFailure)
        assertTrue(runCatching { engine.confirmPair(20000, 2, 1) }.isFailure)
        engine.confirmPair(20000, 1, 3)
        assertTrue(runCatching { engine.setSubSwitches(20000, 2, true, true) }.isFailure)
        engine.poll()
        assertTrue(backend.config.isEmpty())
        engine.setWatchdogEnabled(20000, true)
        val restarted = engine(backend, false)
        restarted.poll()
        assertEquals(setOf(1, 3), backend.config.keys)
        restarted.runKickIwlan(20000)
        assertTrue(backend.switchCalls.all { it.first == 3 })
        backend.subs = backend.subs.take(2)
        restarted.poll()
        assertEquals(false, restarted.isWatchdogEnabled(20000))
        backend.subs += SubMeta(3, 2, "other")
        assertTrue(runCatching { restarted.runKickIwlan(20000) }.isFailure)
    }

    @Test fun roleSwapRequiresExplicitResetEvenAcrossRestart() {
        val backend = Fake()
        val engine = engine(backend)
        engine.runFixAll(20000)
        val required = CarrierConfigSpec.requiredBooleansForRole(false)
        backend.config[2] = required - required.keys.first()
        engine.runFixAll(20000)
        assertEquals(required, backend.config[2])
        backend.defaultId = 2
        val restarted = engine(backend, false)
        assertTrue(runCatching { restarted.runFixAll(20000) }.isFailure)
        assertTrue(runCatching { restarted.confirmPair(20000, 2, 1) }.isFailure)
        assertEquals(required, backend.config[2])
        backend.failClear = true
        assertTrue(!StatusJsonCodec.decodeEvents(restarted.resetCarrierConfig(20000, 1)).single().ok)
        assertEquals(true, StatusJsonCodec.decodeSnapshot(restarted.getStatusJson(20000)).managedCarrierRoles[1])
        backend.failClear = false
        for (id in 1..2) {
            assertTrue(StatusJsonCodec.decodeEvents(restarted.resetCarrierConfig(20000, id)).single().ok)
        }
        restarted.confirmPair(20000, 2, 1)
        restarted.runFixAll(20000)
        assertEquals(required, backend.config[1])
        assertEquals(CarrierConfigSpec.requiredBooleansForRole(true), backend.config[2])
    }

    @Test fun undoAfterRestartPreservesOtherEditsAndDisablesAutomaticRepair() {
        val backend = Fake()
        val engine = engine(backend)
        engine.setWatchdogEnabled(20000, true)
        engine.setIwlanVpnExcluded(20000, true)
        engine.runFixAll(20000)
        engine.runKickIwlan(20000)
        backend.exclusions = Result.success(listOf("other", CarrierConfigSpec.IWLAN_PACKAGE))
        backend.auto[2] = false
        val restarted = engine(backend, false)
        val results = StatusJsonCodec.decodeEvents(restarted.restoreChanges(20000))
        assertEquals(2, results.count { it.op == "carrier_config" && !it.ok })
        assertEquals(3, results.count { it.ok })
        assertEquals(listOf("other"), backend.exclusions.getOrThrow())
        assertEquals(false, backend.switches[2])
        val manual = engine(backend, false)
        manual.poll()
        assertEquals(false, manual.isWatchdogEnabled(20000))
        assertEquals(false, backend.switches[2])
        assertTrue(backend.config.isNotEmpty())
    }

    @Test fun missingSimCanBeRestoredLaterAndStorageFailurePreventsWrites() {
        val backend = Fake()
        val engine = engine(backend)
        backend.storeFailed = true
        engine.setSubSwitches(20000, 2, true, true)
        assertTrue(backend.auto.isEmpty())
        backend.storeFailed = false
        engine.setSubSwitches(20000, 2, true, true)
        val active = backend.subs
        backend.subs = active.take(1)
        assertTrue(StatusJsonCodec.decodeEvents(engine.restoreChanges(20000)).all { !it.ok })
        assertEquals(true, backend.switches[2])
        backend.subs = active
        assertTrue(StatusJsonCodec.decodeEvents(engine.restoreChanges(20000)).all { it.ok })
        assertEquals(false, backend.switches[2])
    }

    @Test fun unverifiedVpnWriteSurvivesRestoreAndDirectRemoval() {
        val backend = Fake()
        val first = engine(backend)
        backend.failExclusionReadAt = 3
        first.setIwlanVpnExcluded(20000, true)
        backend.failExclusionReadAt = Int.MAX_VALUE
        val restarted = engine(backend, false)
        val result = StatusJsonCodec.decodeEvents(restarted.restoreChanges(20000)).single()
        assertEquals("Skipped an unverified change", result.error)
        backend.uid = -1
        repeat(2) { restarted.poll() }
        assertEquals(listOf(CarrierConfigSpec.IWLAN_PACKAGE), backend.exclusions.getOrThrow())
    }

    @Test fun invalidationSurvivesRoundTripsEvenInManualMode() {
        for (observation in 0..4) {
            val backend = Fake()
            val first = engine(backend)
            val active = backend.subs
            if (observation == 0) backend.defaultId = 2 else backend.subs = active.take(1)
            when (observation) {
                0, 1 -> first.poll()
                2 -> assertTrue(runCatching { first.confirmPair(20000, 1, 2) }.isFailure)
                3 -> first.restoreChanges(20000)
                4 -> first.resetCarrierConfig(20000, 1)
            }
            backend.subs = active
            backend.defaultId = 1
            val restarted = engine(backend, false)
            assertTrue(runCatching { restarted.setWatchdogEnabled(20000, true) }.isFailure)
        }
    }

    @Test fun newPairStartsWithFreshHealthAndKickHistory() {
        for (vpn in listOf(false, true)) {
            val backend = Fake()
            val engine = engine(backend)
            if (vpn) backend.connectivity = googleDump
            engine.runFixAll(20000)
            backend.subs = backend.subs.take(1) + SubMeta(3, 1, "new")
            backend.connectivity = ""
            engine.confirmPair(20000, 1, 3)
            val snapshot = StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000))
            assertEquals(0, snapshot.consecutiveDegradedTicks)
            assertEquals(WatchdogHealth.IDLE, snapshot.watchdogHealth)
            engine.runFixAll(20000)
            assertTrue(backend.switchCalls.none { it == 3 to false })
            engine.runKickIwlan(20000)
            backend.subs = backend.subs.take(1) + SubMeta(2, 1, "old")
            engine.confirmPair(20000, 1, 2)
            assertEquals(0L, StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000)).nextKickAllowedAtMs)
        }
    }

    @Test fun removalRestoresKnownSettingsButTransientUpdateDoesNot() {
        val backend = Fake()
        val engine = engine(backend)
        engine.runKickIwlan(20000)
        backend.uid = -1
        engine.poll()
        backend.uid = 20000
        engine.poll()
        backend.uid = -1
        engine.poll()
        assertEquals(true, backend.switches[2])
        assertTrue(!backend.stopped)
        engine.poll()
        assertEquals(false, backend.switches[2])
        assertTrue(backend.stopped)
    }

    private val googleDump = "NetworkAgentInfo{network{105} nc{Transports: VPN Uid: 1000 OwnerUid: 10234}}"

    @Test fun failedVpnWriteAndReadNeverKickAndReportFailures() {
        for (failRead in listOf(false, true)) {
            val backend = Fake()
            backend.connectivity = googleDump
            backend.exclusionSucceeds = false
            if (failRead) backend.failExclusionReadAt = 2
            val engine = engine(backend)
            engine.runFixAll(20000)
            assertTrue(backend.switchCalls.none { !it.second })
            val events = StatusJsonCodec.decodeEvents(engine.getRecentEventsJson(20000))
            assertTrue(events.any { it.op == "vpn_exclusion" && !it.ok })
            assertTrue(events.none { it.op == "kick_cross_sim" })
        }
    }

    @Test fun successfulExclusionWaitsForSnapshotAndOtherVpnsSuppressKick() {
        for (thirdParty in listOf(false, true)) {
            val backend = Fake()
            val otherVpn =
                if (thirdParty) {
                    "\nNetworkAgentInfo{network{106} nc{Transports: VPN Uid: 1000 OwnerUid: 10235}}"
                } else {
                    ""
                }
            backend.connectivity = googleDump + otherVpn
            val engine = engine(backend)
            engine.runFixAll(20000)
            assertTrue(CarrierConfigSpec.IWLAN_PACKAGE in backend.exclusions.getOrThrow())
            assertTrue(backend.switchCalls.none { !it.second })
            engine.runFixAll(20000)
            assertTrue(backend.switchCalls.none { !it.second })
            assertEquals(
                WatchdogHealth.BLOCKED_BY_VPN,
                StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000)).watchdogHealth,
            )
            val events = StatusJsonCodec.decodeEvents(engine.getRecentEventsJson(20000))
            assertEquals(1, events.count { it.op == "vpn_exclusion" })
            backend.connectivity =
                "NetworkAgentInfo{network{105} nc{Transports: VPN Uids: <{0-999, 1001-99999}> OwnerUid: 10234}}" +
                otherVpn
            engine.runFixAll(20000)
            assertEquals(!thirdParty, backend.switchCalls.any { it == 2 to false })
            assertTrue(backend.switchCalls.none { it == 1 to false })
        }
    }

    @Test fun snapshotKeepsMissingIwlanUnknownAndReportsVpnErrorAndDaemonMetadata() {
        val backend = Fake()
        backend.exclusions = Result.failure(IllegalStateException("service unavailable"))
        val engine = engine(backend)
        val snapshot = StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000))
        assertTrue(snapshot.subs.all { it.iwlan == null })
        assertEquals(null, snapshot.vpnByGoogleExcludesIwlan)
        assertEquals("service unavailable", snapshot.vpnExclusionError)
        assertEquals(42, snapshot.daemonVersionCode)
        assertEquals(50L, snapshot.daemonStartTimeMs)
        engine.runFixAll(20000)
        val after = StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000))
        assertEquals(1, after.consecutiveDegradedTicks)
        assertTrue(after.totalRecoveries > 0)
        engine.runKickIwlan(20000)
        val kicked = StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000))
        assertTrue(kicked.totalRecoveries > after.totalRecoveries)
        assertEquals(30100L, kicked.nextKickAllowedAtMs)
    }

    @Test fun loopbackWakeupOnlyPublishesWhenWatchdogDisabled() {
        val backend = Fake()
        val engine = engine(backend)
        engine.setWatchdogEnabled(20000, false)
        val published = java.util.concurrent.CountDownLatch(1)
        XsimDaemon.listenForWakeup { published.countDown() }.use { listener ->
            java.net.Socket("127.0.0.1", listener.port).use {
                it.getOutputStream().write("XSIM".toByteArray())
            }
            assertTrue(published.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(backend.config.isEmpty())
            assertTrue(backend.switchCalls.isEmpty())
            assertEquals("[]", engine.getRecentEventsJson(20000))
        }
    }

    @Test fun manualFixClearsExhaustedConfigRetryBudget() {
        val backend = Fake()
        val machine = SelfHealStateMachine()
        repeat(3) { machine.recordConfigApplyResult(1, false, 100, true) }
        val engine =
            XsimDaemonEngine(
                backend,
                ConfigBroker { subId, overrides ->
                    backend.overrideCarrierConfigDirect(subId, overrides)
                    Result.success(Unit)
                },
                stateMachine = machine,
                expectedAppUid = 20000,
                store = backend,
                sleepFn = {},
                nowMsFn = { 101 },
            )
        engine.confirmPair(20000, 1, 2)
        engine.runFixAll(20000)
        assertEquals(CarrierConfigSpec.requiredBooleansForRole(true), backend.config[1])
    }

    @Test fun verifiesEveryRequiredConfigKeyBeforeCountingRecovery() {
        val backend = Fake()
        val engine =
            XsimDaemonEngine(
                backend,
                ConfigBroker { subId, overrides ->
                    backend.overrideCarrierConfigDirect(
                        subId,
                        overrides.filterKeys { it == "carrier_wfc_ims_available_bool" },
                    )
                    Result.success(Unit)
                },
                expectedAppUid = 20000,
                store = backend,
                sleepFn = {},
            )
        engine.confirmPair(20000, 1, 2)
        engine.runFixAll(20000)
        val events = StatusJsonCodec.decodeEvents(engine.getRecentEventsJson(20000))
        assertTrue(events.filter { it.op == "carrier_config" }.all { !it.ok })
    }

    @Test fun manualKickWithoutCallingSimsHasNoEffects() {
        val backend = Fake()
        backend.subs = listOf(SubMeta(1, 0, "data"))
        val engine =
            XsimDaemonEngine(
                backend,
                ConfigBroker { _, _ -> Result.success(Unit) },
                expectedAppUid = 20000,
                store = backend,
                sleepFn = { error("must not sleep") },
            )
        assertTrue(runCatching { engine.runKickIwlan(20000) }.isFailure)
        assertTrue(backend.switchCalls.isEmpty())
        val snapshot = StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000))
        assertEquals(0, snapshot.totalRecoveries)
        assertEquals(0L, snapshot.nextKickAllowedAtMs)
    }

    @Test fun manualAndAutomaticKickFailuresAreLogged() {
        for (manual in listOf(true, false)) {
            val backend = Fake()
            backend.onSetCrossSim = { _, enabled -> if (!enabled) error("kick failed") }
            val engine =
                XsimDaemonEngine(
                    backend,
                    ConfigBroker { _, _ -> Result.success(Unit) },
                    stateMachine = SelfHealStateMachine(kickDebounceTicks = 1),
                    expectedAppUid = 20000,
                    store = backend,
                    sleepFn = {},
                )
            engine.confirmPair(20000, 1, 2)
            if (manual) engine.runKickIwlan(20000) else engine.runFixAll(20000)
            val event =
                StatusJsonCodec
                    .decodeEvents(engine.getRecentEventsJson(20000))
                    .single { it.op == "kick_cross_sim" }
            assertEquals(false, event.ok)
            assertEquals("2", event.detail)
            assertEquals("kick failed", event.error)
            assertEquals(true, backend.switches[2])
        }
    }

    @Test fun restoreFailureIsSuppressedOnPrimaryKickFailure() {
        val backend = Fake()
        backend.subs = backend.subs + SubMeta(3, 2, "calling 2")
        val primaryError = IllegalStateException("primary failure")
        val restoreFailure = IllegalStateException("restore failure")
        backend.onSetCrossSim = { subId, enabled ->
            if (enabled && subId == 2) throw restoreFailure
        }
        val engine =
            XsimDaemonEngine(
                backend,
                ConfigBroker { _, _ -> Result.success(Unit) },
                expectedAppUid = 20000,
                store = backend,
                sleepFn = { throw primaryError },
            )
        engine.confirmPair(20000, 1, 2)
        val failure = runCatching { HiddenApiReflector.invokeCompat(engine, "kick", listOf(2)) }.exceptionOrNull()
        org.junit.Assert.assertSame(primaryError, failure)
        assertEquals(listOf(restoreFailure), primaryError.suppressed.toList())
        assertEquals(null, backend.switches[3])
        engine.runKickIwlan(20000)
        val event = StatusJsonCodec.decodeEvents(engine.getRecentEventsJson(20000)).single()
        assertEquals(false, event.ok)
        assertEquals("primary failure", event.error)
        assertEquals(0, StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000)).totalRecoveries)
    }

    @Test fun restoreFailureWithoutPrimaryFailureIsLogged() {
        val backend = Fake()
        backend.onSetCrossSim = { _, enabled -> if (enabled) error("restore failed") }
        val engine = engine(backend)
        engine.runKickIwlan(20000)
        val event = StatusJsonCodec.decodeEvents(engine.getRecentEventsJson(20000)).single()
        assertEquals(false, event.ok)
        assertEquals("restore failed", event.error)
        assertEquals(0, StatusJsonCodec.decodeSnapshot(engine.getStatusJson(20000)).totalRecoveries)
    }
}
