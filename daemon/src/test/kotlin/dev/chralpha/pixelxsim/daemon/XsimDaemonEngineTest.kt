package dev.chralpha.pixelxsim.daemon

import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XsimDaemonEngineTest {
    private class Fake : TelephonyBackend {
        val switches = mutableMapOf<Int, Boolean>()

        override fun getDefaultDataSubId() = 1

        override fun getActiveSubs() = listOf(SubMeta(1, 0, "data"), SubMeta(2, 1, "calling"))

        override fun readCarrierConfigBooleans(
            subId: Int,
            keys: Set<String>,
        ) = keys.associateWith { false as Boolean? }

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
            switches[subId] = enabled
        }

        override fun isImsRegistered(subId: Int) = false

        override fun getImsRegTechnology(subId: Int) = -1

        override fun readIwlanDump() = ""

        override fun readConnectivityDump() = ""

        override fun resolvePackageForUid(uid: Int) = null

        override fun getGoogleVpnExclusionList(userId: Int) = emptyList<String>()

        override fun setGoogleVpnExclusionList(
            userId: Int,
            packages: List<String>,
        ) = true

        override fun overrideCarrierConfigDirect(
            subId: Int,
            overrides: Map<String, Boolean>,
        ) { }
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
        assertEquals(true, backend.switches[1])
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
}
