package dev.chralpha.pixelxsim.daemon

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XsimDaemonEngineTest {
    private class Fake : TelephonyBackend {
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
        ) = keys.associateWith { config[subId]?.get(it) }

        override fun isAutoDataSwitchEnabled(subId: Int) = false

        override fun setAutoDataSwitchEnabled(
            subId: Int,
            enabled: Boolean,
        ) { }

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
            overrides: Map<String, Boolean>,
        ) {
            config[subId] = overrides.toMap()
        }
    }

    @Test fun rejectsUnauthorizedUid() {
        val engine = XsimDaemonEngine(Fake(), ConfigBroker { _, _ -> Result.success(Unit) }, expectedAppUid = 20000)
        assertTrue(runCatching { engine.getStatusJson(1234) }.exceptionOrNull() is SecurityException)
    }

    @Test fun kickRestoresSwitchWhenSleepFails() {
        val backend = Fake()
        val engine =
            XsimDaemonEngine(
                backend,
                ConfigBroker { _, _ -> Result.success(Unit) },
                expectedAppUid = 20000,
                sleepFn = { throw InterruptedException("test") },
            )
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
                stateMachine = SelfHealStateMachine(kickDebounceTicks = 1),
                sleepFn = {},
            )
        repeat(20) { engine.runKickIwlan(20000) }
        val json = engine.getRecentEventsJson(20000)
        assertTrue(json.startsWith("["))
        assertTrue(json.contains("kick_cross_sim"))
    }

    private fun engine(
        backend: Fake,
        now: () -> Long = { 100L },
    ) = XsimDaemonEngine(
        backend,
        ConfigBroker { subId, overrides ->
            backend.overrideCarrierConfigDirect(subId, overrides)
            Result.success(Unit)
        },
        expectedAppUid = 20000,
        sleepFn = {},
        nowMsFn = now,
        versionCode = 42,
        startTimeMs = 50,
    )

    @Test fun replacementPreservesRoleBundleOnPartialDriftAndBidirectionalDdsSwap() {
        val backend = Fake()
        val engine = engine(backend)
        engine.runFixAll(20000)
        val required = CarrierConfigSpec.requiredBooleansForRole(false)
        assertEquals(required, backend.config[2])
        val missing = required.keys.first()
        backend.config[2] = required - missing
        engine.runFixAll(20000)
        assertEquals(required, backend.config[2])
        for (dds in listOf(2, 1)) {
            backend.defaultId = dds
            engine.runFixAll(20000)
            for (sub in listOf(1, 2)) {
                assertEquals(CarrierConfigSpec.requiredBooleansForRole(sub == dds), backend.config[sub])
                assertEquals(sub == dds, backend.config.getValue(sub).containsKey("force_home_network_bool"))
            }
        }
    }

    @Test fun restartReplacesStaleRoleBundlesForDdsSwapsBeforeAndAfterStartup() {
        for (swapBeforeStartup in listOf(true, false)) {
            val backend = Fake()
            val first = engine(backend)
            first.runFixAll(20000)
            assertEquals(CarrierConfigSpec.requiredBooleansForRole(true), backend.config[1])
            assertEquals(CarrierConfigSpec.requiredBooleansForRole(false), backend.config[2])
            first.shutdown(20000)
            backend.config[1] = CarrierConfigSpec.requiredBooleansForRole(false) + ("force_home_network_bool" to true)
            backend.config[2] = backend.config.getValue(2) + ("force_home_network_bool" to true)
            if (swapBeforeStartup) backend.defaultId = 2
            val restarted = engine(backend)
            val before = StatusJsonCodec.decodeSnapshot(restarted.getStatusJson(20000))
            assertTrue(before.subs.all { it.missingCarrierConfigKeys.isEmpty() })
            restarted.runFixAll(20000)
            if (!swapBeforeStartup) {
                assertEquals(CarrierConfigSpec.requiredBooleansForRole(true), backend.config[1])
                assertEquals(CarrierConfigSpec.requiredBooleansForRole(false), backend.config[2])
                backend.defaultId = 2
                restarted.runFixAll(20000)
            }
            assertEquals(CarrierConfigSpec.requiredBooleansForRole(false), backend.config[1])
            assertEquals(CarrierConfigSpec.requiredBooleansForRole(true), backend.config[2])
            val events = StatusJsonCodec.decodeEvents(restarted.getRecentEventsJson(20000))
            assertEquals(if (swapBeforeStartup) 2 else 4, events.count { it.op == "carrier_config" && it.ok })
            restarted.runFixAll(20000)
            assertEquals(
                events.count { it.op == "carrier_config" },
                StatusJsonCodec.decodeEvents(restarted.getRecentEventsJson(20000)).count { it.op == "carrier_config" },
            )
        }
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
                sleepFn = {},
                nowMsFn = { 101 },
            )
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
                sleepFn = {},
            )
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
                sleepFn = { error("must not sleep") },
            )
        assertEquals("[]", engine.runKickIwlan(20000))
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
                    sleepFn = {},
                )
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

    @Test fun restoreFailureIsSuppressedOnPrimaryKickFailureAndAllRestoresAreAttempted() {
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
                sleepFn = { throw primaryError },
            )
        val failure = runCatching { HiddenApiReflector.invokeCompat(engine, "kick", listOf(2, 3)) }.exceptionOrNull()
        org.junit.Assert.assertSame(primaryError, failure)
        assertEquals(listOf(restoreFailure), primaryError.suppressed.toList())
        assertEquals(true, backend.switches[3])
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
