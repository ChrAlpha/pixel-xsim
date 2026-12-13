package dev.chralpha.pixelxsim.daemon

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidTelephonyBackendTest {
    class VpnManager {
        var args: List<Any>? = null
        var readFails = false
        var writeResult = false

        fun getAppExclusionList(
            userId: Int,
            vpnPackage: String,
        ): List<String> {
            args = listOf(userId, vpnPackage)
            check(!readFails) { "vpn read failed" }
            return listOf("existing")
        }

        fun setAppExclusionList(
            userId: Int,
            vpnPackage: String,
            packages: List<String>,
        ): Boolean {
            args = listOf(userId, vpnPackage, packages)
            return writeResult
        }
    }

    @Test fun vpnContractUsesUserFirstAndPropagatesResults() {
        val manager = VpnManager()
        val backend = AndroidTelephonyBackend { _, _ -> manager }
        assertEquals(listOf("existing"), backend.getGoogleVpnExclusionList(10).getOrThrow())
        assertEquals(listOf(10, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE), manager.args)
        assertEquals(false, backend.setGoogleVpnExclusionList(10, listOf("iwlan")))
        assertEquals(listOf(10, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, listOf("iwlan")), manager.args)
        manager.writeResult = true
        assertEquals(true, backend.setGoogleVpnExclusionList(10, listOf("iwlan")))
        manager.readFails = true
        assertTrue(backend.getGoogleVpnExclusionList(10).isFailure)
    }
}
