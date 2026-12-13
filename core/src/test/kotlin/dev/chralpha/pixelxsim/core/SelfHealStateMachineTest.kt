package dev.chralpha.pixelxsim.core

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealAction
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.VpnNetworkInfo
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfHealStateMachineTest {
    private val data = SimStatus(1, 0, "Data", true, imsRegistered = true, imsTechCode = 1)
    private val calling = SimStatus(2, 1, "Calling", false, imsRegistered = true, imsTechCode = 1)

    private fun snapshot(vararg sims: SimStatus): DaemonSnapshot =
        DaemonSnapshot(0, 1, 100, 2000, 0, true, 1, subs = sims.toList())

    private fun unhealthy(): DaemonSnapshot = snapshot(data, calling.copy(imsRegistered = false))

    private fun confirmedMachine() =
        SelfHealStateMachine().apply {
            recordConfigApplyResult(data.subId, true, 0, data.isDefaultData)
            recordConfigApplyResult(calling.subId, true, 0, calling.isDefaultData)
        }

    @Test
    fun startupAppliesFullRoleBundlesOnceEvenWhenRequiredKeysArePresent() {
        val machine = SelfHealStateMachine()
        val snap = snapshot(data, calling)
        val actions = machine.evaluate(snap, 0).actions
        assertEquals(
            snap.subs.map {
                HealAction.ApplyCarrierConfig(
                    it.subId,
                    CarrierConfigSpec.requiredBooleansForRole(it.isDefaultData),
                )
            },
            actions,
        )
        snap.subs.forEach { machine.recordConfigApplyResult(it.subId, true, 0, it.isDefaultData) }
        repeat(3) { assertTrue(machine.evaluate(snap, it + 1L).actions.isEmpty()) }
    }

    @Test
    fun restartWithSwappedRolesAppliesFullBundlesEvenWhenRequiredKeysArePresent() {
        val swapped =
            snapshot(data.copy(isDefaultData = false), calling.copy(isDefaultData = true)).copy(defaultDataSubId = 2)
        val restarted = SelfHealStateMachine()
        assertEquals(
            swapped.subs.map {
                HealAction.ApplyCarrierConfig(it.subId, CarrierConfigSpec.requiredBooleansForRole(it.isDefaultData))
            },
            restarted.evaluate(swapped, 0).actions,
        )
        swapped.subs.forEach { restarted.recordConfigApplyResult(it.subId, true, 0, it.isDefaultData) }
        assertTrue(restarted.evaluate(swapped, 1).actions.isEmpty())
    }

    @Test
    fun singleSimAndMissingRolesIdle() {
        val machine = confirmedMachine()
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
        val machine = confirmedMachine()
        assertTrue(machine.evaluate(snapshot(data, calling), 0).actions.isEmpty())
        val result = machine.evaluate(snapshot(data, calling.copy(crossSimEnabled = false)), 0)
        assertEquals(WatchdogHealth.HEALTHY, result.health)
        assertEquals(listOf(HealAction.EnableSwitches(2, false, true)), result.actions)
    }

    @Test
    fun configFailureCooldownCapAndSuccessReset() {
        val machine = confirmedMachine()
        val key = "force_home_network_bool"
        val drifted = snapshot(data.copy(missingCarrierConfigKeys = listOf(key)), calling)
        repeat(3) { index ->
            val time = index * 30_000L
            assertEquals(
                listOf(HealAction.ApplyCarrierConfig(1, CarrierConfigSpec.requiredBooleansForRole(true))),
                machine.evaluate(drifted, time).actions,
            )
            machine.recordConfigApplyResult(1, false, time, true)
            assertTrue(machine.evaluate(drifted, time + 29_999).actions.isEmpty())
        }
        assertTrue(machine.evaluate(drifted, 90_000).actions.isEmpty())
        machine.recordConfigApplyResult(1, true, 90_000, true)
        assertEquals(1, machine.evaluate(drifted, 90_000).actions.size)
        repeat(3) { machine.recordConfigApplyResult(1, false, 100_000, true) }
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
        val actions = confirmedMachine().evaluate(snapshot(data, drifted), 0).actions
        assertEquals(
            listOf(
                HealAction.ApplyCarrierConfig(2, CarrierConfigSpec.requiredBooleansForRole(false)),
                HealAction.EnableSwitches(2, true, true),
            ),
            actions,
        )
        assertTrue(confirmedMachine().evaluate(snapshot(data, calling), 0).actions.isEmpty())
    }

    @Test
    fun googleVpnExclusionWaitsForObservedUidUnblockBeforeKick() {
        val google = VpnNetworkInfo(123, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, true)
        val machine = confirmedMachine()
        val blocked = unhealthy().copy(vpns = listOf(google), vpnByGoogleExcludesIwlan = false)
        val result = machine.evaluate(blocked, 0)
        assertEquals(WatchdogHealth.BLOCKED_BY_VPN, result.health)
        assertEquals(listOf(HealAction.ExcludeIwlanFromGoogleVpn), result.actions)
        val excluded = machine.evaluate(blocked.copy(vpnByGoogleExcludesIwlan = true), 1)
        assertEquals(WatchdogHealth.BLOCKED_BY_VPN, excluded.health)
        assertTrue(excluded.actions.isEmpty())
        val unblocked =
            machine.evaluate(
                blocked.copy(vpns = listOf(google.copy(coversUid1000 = false)), vpnByGoogleExcludesIwlan = true),
                2,
            )
        assertEquals(listOf(HealAction.KickCrossSim(listOf(2), "vpn_unblocked")), unblocked.actions)
        val unknown = confirmedMachine().evaluate(blocked.copy(vpnByGoogleExcludesIwlan = null), 0)
        assertEquals(WatchdogHealth.BLOCKED_BY_VPN, unknown.health)
        assertTrue(unknown.actions.isEmpty())
    }

    @Test
    fun thirdPartyVpnSuppressesKickAndUnblockedImmediatelyKicks() {
        val machine = confirmedMachine()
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
        val machine = confirmedMachine()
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
    fun multipleCallingSimsKickImmediatelyOnVpnUnblockDuringCooldown() {
        val machine = confirmedMachine()
        machine.recordConfigApplyResult(3, true, 0, false)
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
        val unblocked = machine.evaluate(snap, 3)
        assertTrue(3 < unblocked.nextKickAllowedAtMs)
        assertEquals(listOf(HealAction.KickCrossSim(listOf(2, 3), "vpn_unblocked")), unblocked.actions)
        assertEquals(WatchdogHealth.RECOVERING, unblocked.health)
        assertEquals(0, unblocked.consecutiveDegradedTicks)
        machine.recordKickExecuted(3)
        assertTrue(machine.evaluate(snap, 60_002).actions.isEmpty())
        assertEquals(
            listOf(HealAction.KickCrossSim(listOf(2, 3), "ims_unregistered")),
            machine.evaluate(snap, 60_003).actions,
        )
    }

    @Test
    fun vpnUnblockKicksAllCallingSimsDespiteStaleHealthyIms() {
        for (tech in listOf(1, 2, 0)) {
            val machine = confirmedMachine()
            machine.recordConfigApplyResult(3, true, 0, false)
            val snap = snapshot(data, calling.copy(imsTechCode = tech), calling.copy(subId = 3, imsTechCode = tech))
            machine.evaluate(snap.copy(vpns = listOf(VpnNetworkInfo(2, "third-party", true))), 0)
            val unblocked = machine.evaluate(snap, 1)
            assertEquals(listOf(HealAction.KickCrossSim(listOf(2, 3), "vpn_unblocked")), unblocked.actions)
            assertEquals(WatchdogHealth.RECOVERING, unblocked.health)
            assertEquals(0, unblocked.consecutiveDegradedTicks)
        }
    }

    @Test
    fun thirdPartyVpnBlocksEvenWhenGoogleExclusionConfirmed() {
        val vpns =
            listOf(
                VpnNetworkInfo(1, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, true),
                VpnNetworkInfo(2, "third-party", true),
            )
        val result = confirmedMachine().evaluate(unhealthy().copy(vpns = vpns, vpnByGoogleExcludesIwlan = true), 0)
        assertEquals(WatchdogHealth.BLOCKED_BY_VPN, result.health)
        assertTrue(result.actions.isEmpty())
    }

    @Test fun cappedConfigRetriesResumeAfterBoundedCooldown() {
        val machine = confirmedMachine()
        val drifted = snapshot(data, calling.copy(missingCarrierConfigKeys = listOf("carrier_wfc_ims_available_bool")))
        repeat(3) { index ->
            val time = index * machine.configRetryCooldownMs
            assertTrue(machine.evaluate(drifted, time).actions.single() is HealAction.ApplyCarrierConfig)
            machine.recordConfigApplyResult(2, false, time, false)
        }
        val deadline = 2 * machine.configRetryCooldownMs + machine.configExhaustedCooldownMs
        assertTrue(machine.evaluate(drifted, deadline - 1).actions.isEmpty())
        assertTrue(machine.evaluate(drifted, deadline).actions.single() is HealAction.ApplyCarrierConfig)
        machine.recordConfigApplyResult(2, true, deadline, false)
        assertEquals(WatchdogHealth.HEALTHY, machine.evaluate(snapshot(data, calling), deadline + 1).health)
    }

    @Test fun imsHealthIncludesCellularAndUnknownIwlanButRejectsBrokenWifiTunnel() {
        for (tech in ImsTech.entries) {
            for (epdg in listOf(null, false, true)) {
                val sim =
                    calling.copy(
                        imsTechCode = tech.code,
                        iwlan =
                            epdg?.let {
                                dev.chralpha.pixelxsim.core.model
                                    .IwlanSubState(2, false, it)
                            },
                    )
                val healthy =
                    when (tech) {
                        ImsTech.UNKNOWN -> false
                        ImsTech.WIFI, ImsTech.CROSS_SIM ->
                            epdg !=
                                false
                        else -> true
                    }
                val result = SelfHealStateMachine(kickDebounceTicks = 1).evaluate(snapshot(data, sim), 0)
                assertEquals(healthy, result.health == WatchdogHealth.HEALTHY)
                assertEquals(!healthy, result.actions.any { it is HealAction.KickCrossSim })
            }
        }
    }

    @Test fun failedRoleReplacementRemainsPendingEvenWithoutMissingKeys() {
        val machine = confirmedMachine()
        val swapped =
            snapshot(
                data.copy(isDefaultData = false),
                calling.copy(isDefaultData = true),
            ).copy(defaultDataSubId = 2)
        assertEquals(
            listOf(
                HealAction.ApplyCarrierConfig(1, CarrierConfigSpec.requiredBooleansForRole(false)),
                HealAction.ApplyCarrierConfig(2, CarrierConfigSpec.requiredBooleansForRole(true)),
            ),
            machine.evaluate(swapped, 1).actions,
        )
        machine.recordConfigApplyResult(2, true, 1, true)
        machine.recordConfigApplyResult(1, false, 1, false)
        assertTrue(machine.evaluate(swapped, machine.configRetryCooldownMs).actions.isEmpty())
        assertTrue(
            machine
                .evaluate(
                    swapped,
                    machine.configRetryCooldownMs + 1,
                ).actions
                .single() is HealAction.ApplyCarrierConfig,
        )
        machine.recordConfigApplyResult(1, true, machine.configRetryCooldownMs + 1, false)
        assertTrue(machine.evaluate(swapped, machine.configRetryCooldownMs + 2).actions.isEmpty())
    }
}
