package dev.chralpha.pixelxsim.core

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealAction
import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.VpnNetworkInfo
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfHealStateMachineTest {
    private val data = SimStatus(1, 0, "Data", true, imsRegistered = true)
    private val calling = SimStatus(2, 1, "Calling", false, imsRegistered = true)

    private fun snapshot(vararg sims: SimStatus): DaemonSnapshot =
        DaemonSnapshot(0, 1, 100, 2000, 0, true, 1, subs = sims.toList())

    private fun unhealthy(): DaemonSnapshot = snapshot(data, calling.copy(imsRegistered = false))

    @Test
    fun singleSimAndMissingRolesIdle() {
        val machine = SelfHealStateMachine()
        for (snap in listOf(
            snapshot(),
            snapshot(data),
            snapshot(calling),
            snapshot(data, data.copy(subId = 3)),
            snapshot(calling, calling.copy(subId = 3)),
        )) {
            val result = machine.evaluate(snap, 0)
            assertEquals(WatchdogHealth.IDLE, result.health)
            assertTrue(result.actions.isEmpty())
        }
    }

    @Test
    fun healthyDualSimNoOpAndPendingFixesPreserved() {
        val machine = SelfHealStateMachine()
        assertTrue(machine.evaluate(snapshot(data, calling), 0).actions.isEmpty())
        val result = machine.evaluate(snapshot(data, calling.copy(crossSimEnabled = false)), 0)
        assertEquals(WatchdogHealth.HEALTHY, result.health)
        assertEquals(listOf(HealAction.EnableSwitches(2, false, true)), result.actions)
    }

    @Test
    fun configFailureCooldownCapAndSuccessReset() {
        val machine = SelfHealStateMachine()
        val key = "force_home_network_bool"
        val drifted = snapshot(data.copy(missingCarrierConfigKeys = listOf(key)), calling)
        repeat(3) { index ->
            val time = index * 30_000L
            assertEquals(
                listOf(HealAction.ApplyCarrierConfig(1, mapOf(key to true))),
                machine.evaluate(drifted, time).actions,
            )
            machine.recordConfigApplyResult(1, false, time)
            assertTrue(machine.evaluate(drifted, time + 29_999).actions.isEmpty())
        }
        assertTrue(machine.evaluate(drifted, 90_000).actions.isEmpty())
        machine.recordConfigApplyResult(1, true, 90_000)
        assertEquals(1, machine.evaluate(drifted, 90_000).actions.size)
        repeat(3) { machine.recordConfigApplyResult(1, false, 100_000) }
        machine.evaluate(snapshot(data, calling), 100_000)
        assertEquals(1, machine.evaluate(drifted, 100_000).actions.size)
    }

    @Test
    fun allCallingConfigAndSwitchDriftRepaired() {
        val key = "carrier_cross_sim_ims_available_bool"
        val drifted =
            calling.copy(
                missingCarrierConfigKeys = listOf(key),
                autoDataSwitchEnabled = false,
                crossSimEnabled = false,
            )
        val actions = SelfHealStateMachine().evaluate(snapshot(data, drifted), 0).actions
        assertEquals(
            listOf(HealAction.ApplyCarrierConfig(2, mapOf(key to true)), HealAction.EnableSwitches(2, true, true)),
            actions,
        )
        assertTrue(SelfHealStateMachine().evaluate(snapshot(data, calling), 0).actions.isEmpty())
    }

    @Test
    fun googleVpnExclusionRequestedAndConfirmedBeforeKick() {
        val google = VpnNetworkInfo(123, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, true)
        val machine = SelfHealStateMachine()
        val blocked = unhealthy().copy(vpns = listOf(google), vpnByGoogleExcludesIwlan = false)
        val result = machine.evaluate(blocked, 0)
        assertEquals(WatchdogHealth.BLOCKED_BY_VPN, result.health)
        assertEquals(listOf(HealAction.ExcludeIwlanFromGoogleVpn), result.actions)
        val excluded = machine.evaluate(blocked.copy(vpnByGoogleExcludesIwlan = true), 1)
        assertEquals(listOf(HealAction.KickCrossSim(listOf(2), "vpn_unblocked")), excluded.actions)
        val unknown = SelfHealStateMachine().evaluate(blocked.copy(vpnByGoogleExcludesIwlan = null), 0)
        assertEquals(WatchdogHealth.BLOCKED_BY_VPN, unknown.health)
        assertTrue(unknown.actions.isEmpty())
    }

    @Test
    fun thirdPartyVpnSuppressesKickAndUnblockedImmediatelyKicks() {
        val machine = SelfHealStateMachine()
        val vpn = VpnNetworkInfo(999, "com.example.tun", true)
        repeat(5) {
            val blocked = machine.evaluate(unhealthy().copy(vpns = listOf(vpn)), it.toLong())
            assertEquals(WatchdogHealth.BLOCKED_BY_VPN, blocked.health)
            assertTrue(blocked.actions.isEmpty())
        }
        val unblocked = machine.evaluate(unhealthy().copy(vpns = listOf(vpn.copy(coversUid1000 = false))), 5)
        assertEquals(listOf(HealAction.KickCrossSim(listOf(2), "vpn_unblocked")), unblocked.actions)
        assertEquals(0, unblocked.consecutiveDegradedTicks)
    }

    @Test
    fun twoTickDebounceAndExponentialBackoffAndRecovery() {
        val machine = SelfHealStateMachine()
        assertEquals(WatchdogHealth.DEGRADED, machine.evaluate(unhealthy(), 0).health)
        val second = machine.evaluate(unhealthy(), 1)
        assertEquals(2, second.consecutiveDegradedTicks)
        assertEquals(listOf(HealAction.KickCrossSim(listOf(2), "ims_unregistered")), second.actions)
        var now = 1L
        for (backoff in listOf(30_000L, 60_000L, 120_000L, 240_000L, 300_000L, 300_000L)) {
            machine.recordKickExecuted(now)
            val before = machine.evaluate(unhealthy(), now + backoff - 1)
            assertEquals(now + backoff, before.nextKickAllowedAtMs)
            assertTrue(before.actions.isEmpty())
            now += backoff
            assertTrue(machine.evaluate(unhealthy(), now).actions.single() is HealAction.KickCrossSim)
        }
        val recovered = machine.evaluate(snapshot(data, calling), now)
        assertEquals(WatchdogHealth.HEALTHY, recovered.health)
        assertEquals(0, recovered.consecutiveDegradedTicks)
        machine.recordKickExecuted(now)
        assertEquals(now + 30_000L, machine.evaluate(unhealthy(), now).nextKickAllowedAtMs)
    }

    @Test
    fun multipleUnhealthyCallingSimsAndVpnUnblockRespectsCooldown() {
        val machine = SelfHealStateMachine()
        val snap = snapshot(data, calling.copy(imsRegistered = null), calling.copy(subId = 3, imsRegistered = false))
        machine.evaluate(snap, 0)
        val kick =
            machine
                .evaluate(snap, 1)
                .actions
                .filterIsInstance<HealAction.KickCrossSim>()
                .single()
        assertEquals(listOf(2, 3), kick.subIds)
        machine.recordKickExecuted(1)
        machine.evaluate(snap.copy(vpns = listOf(VpnNetworkInfo(2, "third-party", true))), 2)
        assertFalse(machine.evaluate(snap, 3).actions.any { it is HealAction.KickCrossSim })
        assertTrue(machine.evaluate(snap, 30_001).actions.single() is HealAction.KickCrossSim)
    }

    @Test
    fun thirdPartyVpnBlocksEvenWhenGoogleExclusionConfirmed() {
        val vpns =
            listOf(
                VpnNetworkInfo(1, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, true),
                VpnNetworkInfo(2, "third-party", true),
            )
        val result = SelfHealStateMachine().evaluate(unhealthy().copy(vpns = vpns, vpnByGoogleExcludesIwlan = true), 0)
        assertEquals(WatchdogHealth.BLOCKED_BY_VPN, result.health)
        assertTrue(result.actions.isEmpty())
    }
}
