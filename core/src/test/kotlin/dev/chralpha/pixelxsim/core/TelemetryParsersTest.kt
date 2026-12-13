package dev.chralpha.pixelxsim.core

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.core.model.parseConnectivityDump
import dev.chralpha.pixelxsim.core.model.parseIwlanDump
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryParsersTest {
    @Test
    fun pixelStyleIwlanProvidersFromAndroid16Through18() {
        // Representative dumpsys activity service com.google.android.iwlan layouts.
        for (android in 16..18) {
            val dump =
                """
                SERVICE com.google.android.iwlan/.IwlanDataService $android
                ---- IwlanDataServiceProvider[0] ----
                    subID: 7
                    isNetworkConnected: true
                    Has ePDG connected for normal session: true
                    EpdgTunnelManager:
                        mIkeSessionNetwork: 101
                ---- IwlanDataServiceProvider[1] ----
                    subID: 12
                    isNetworkConnected: true
                    Has ePDG connected for normal session: false
                    EpdgTunnelManager:
                        mIkeSessionNetwork: 105
                ---- IwlanDataServiceProvider[2] ----
                    subID: -1
                    isNetworkConnected: false
                    Has ePDG connected for normal session: false
                """.trimIndent()
            val parsed = parseIwlanDump(dump)
            assertEquals(3, parsed.size)
            assertEquals(IwlanSubState(7, true, true, "101"), parsed[7])
            assertEquals(IwlanSubState(12, true, false, "105"), parsed[12])
            assertEquals(IwlanSubState(-1, false, false, null), parsed[-1])
        }
        assertTrue(parseIwlanDump("service not running").isEmpty())
        assertTrue(parseIwlanDump("---- IwlanDataServiceProvider[0] ----\nsubID: unknown").isEmpty())
    }

    @Test
    fun connectivityGoogleVpnAndTunProxyAndExcludedRanges() {
        val dump =
            """
            Active default network: 101
            Current Networks:
            NetworkAgentInfo{network{101} ni{WIFI CONNECTED} nc{Transports: WIFI Capabilities: INTERNET OwnerUid: 1000}}
            NetworkAgentInfo{network{105} ni{VPN CONNECTED} nc{Transports: WIFI|VPN Uids: <{0-99999}> OwnerUid: 10234}}
            NetworkAgentInfo{network{106} ni{VPN CONNECTED} nc{Transports: VPN Uids: <{0-999, 1001-99999}> OwnerUid: 10235}}
            NetworkAgentInfo{network{107} ni{VPN CONNECTED} nc{Transports: VPN Uids: <{1000}> OwnerUid: 10236}}
            NetworkAgentInfo{network{108} ni{VPN CONNECTED} nc{Transports: CELLULAR|VPN Uids: <{0-1000}> OwnerUid: 10237}}
            NetworkAgentInfo{network{109} ni{VPN CONNECTED} nc{Transports: VPN Uids: <{1000-2000}> OwnerUid: 10238}}
            NetworkAgentInfo{network{110} ni{VPN CONNECTED} nc{Transports: VPN OwnerUid: 10239}}
            """.trimIndent()
        val google = CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE
        val snapshot =
            parseConnectivityDump(dump) {
                when (it) {
                    10234 -> google
                    10235 -> "com.example.excluded"
                    10236 -> "com.example.tunproxy"
                    else -> null
                }
            }
        assertEquals("101", snapshot.defaultNetwork)
        assertEquals(6, snapshot.vpns.size)
        assertEquals(google, snapshot.vpns[0].ownerPackage)
        assertTrue(snapshot.vpns[0].coversUid1000)
        assertFalse(snapshot.vpns[1].coversUid1000)
        assertTrue(snapshot.vpns[2].coversUid1000)
        assertTrue(snapshot.vpns[3].coversUid1000)
        assertTrue(snapshot.vpns[4].coversUid1000)
        assertFalse(snapshot.vpns[5].coversUid1000)
        assertEquals("", snapshot.vpns[5].ownerPackage)
        val empty = parseConnectivityDump("") { null }
        assertNull(empty.defaultNetwork)
        assertTrue(empty.vpns.isEmpty())
    }

    @Test
    fun androidSingularUidRestrictionsBlockHealing() {
        for (uid in listOf(1000, 1001)) {
            for (owner in listOf(CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, "com.example.tun")) {
                val dump = "NetworkAgentInfo{network{105} nc{Transports: VPN Uid: $uid OwnerUid: 10234}}"
                val vpns = parseConnectivityDump(dump) { owner }.vpns
                assertEquals(uid == 1000, vpns.single().coversUid1000)
                val snapshot =
                    DaemonSnapshot(
                        0,
                        1,
                        100,
                        2000,
                        0,
                        true,
                        1,
                        subs =
                            listOf(
                                SimStatus(1, 0, "Data", true),
                                SimStatus(2, 1, "Calling", false, imsRegistered = false),
                            ),
                        vpns = vpns,
                        vpnByGoogleExcludesIwlan = false,
                    )
                val machine =
                    dev.chralpha.pixelxsim.core.model
                        .SelfHealStateMachine()
                machine.evaluate(snapshot, 0)
                val result = machine.evaluate(snapshot, 1)
                if (uid == 1000) {
                    assertEquals(dev.chralpha.pixelxsim.core.model.WatchdogHealth.BLOCKED_BY_VPN, result.health)
                    assertFalse(result.actions.any { it is dev.chralpha.pixelxsim.core.model.HealAction.KickCrossSim })
                    if (owner == CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE) {
                        assertTrue(
                            result.actions.contains(
                                dev.chralpha.pixelxsim.core.model.HealAction.ExcludeIwlanFromGoogleVpn,
                            ),
                        )
                    }
                } else {
                    assertTrue(result.actions.any { it is dev.chralpha.pixelxsim.core.model.HealAction.KickCrossSim })
                }
            }
        }
    }

    @Test
    fun carrierOverridesAndTelemetrySerialization() {
        val required = CarrierConfigSpec.requiredBooleansForRole(false)
        assertEquals(10, required.size)
        assertEquals(mapOf("force_home_network_bool" to true), CarrierConfigSpec.requiredBooleansForRole(true))
        val values = required.mapValues { true as Boolean? }.toMutableMap()
        values["carrier_volte_available_bool"] = false
        values["carrier_wfc_ims_available_bool"] = null
        assertEquals(
            mapOf("carrier_wfc_ims_available_bool" to true, "carrier_volte_available_bool" to true),
            CarrierConfigSpec.computeMissingOverrides(values, required),
        )
        val snapshot =
            DaemonSnapshot(
                123,
                1,
                456,
                2000,
                100,
                true,
                7,
                subs =
                    listOf(
                        SimStatus(7, 0, "Data SIM", true, imsRegistered = true, iwlan = IwlanSubState(7, true, true)),
                    ),
            )
        assertEquals(snapshot, StatusJsonCodec.decodeSnapshot(StatusJsonCodec.encodeSnapshot(snapshot)))
        val withNewField = StatusJsonCodec.encodeSnapshot(snapshot).dropLast(1) + ",\"futureField\":42}"
        assertEquals(snapshot, StatusJsonCodec.decodeSnapshot(withNewField))
        val events = listOf(HealEvent(1, "kick", 7), HealEvent(2, "config", ok = false, error = "denied"))
        assertEquals(events, StatusJsonCodec.decodeEvents(StatusJsonCodec.encodeEvents(events)))
        for (tech in ImsTech.entries) assertEquals(tech, ImsTech.fromCode(tech.code))
        assertEquals(ImsTech.UNKNOWN, ImsTech.fromCode(99))
    }
}
