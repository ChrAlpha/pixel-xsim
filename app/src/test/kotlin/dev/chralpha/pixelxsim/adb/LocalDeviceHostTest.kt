package dev.chralpha.pixelxsim.adb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.NetworkInterface

class LocalDeviceHostTest {
    @Test fun acceptsLoopbackAndLocalInterfacesAndRejectsRemoteAddresses() {
        for (host in listOf("127.0.0.1", "::1", "localhost")) {
            assertTrue(WirelessAdbActivator.isLocalDeviceHost(host))
        }
        for (network in NetworkInterface.getNetworkInterfaces().toList()) {
            for (address in network.inetAddresses.toList()) {
                assertTrue(WirelessAdbActivator.isLocalDeviceHost(address.hostAddress!!))
            }
        }
        assertFalse(WirelessAdbActivator.isLocalDeviceHost("192.0.2.1"))
        assertFalse(WirelessAdbActivator.isLocalDeviceHost("2001:db8::1"))
    }
}
