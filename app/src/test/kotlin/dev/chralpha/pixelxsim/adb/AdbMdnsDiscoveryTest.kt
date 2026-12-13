package dev.chralpha.pixelxsim.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet6Address
import java.net.InetAddress
import java.net.ServerSocket

class AdbMdnsDiscoveryTest {
    private val ipv4 = InetAddress.getByName("192.0.2.1")
    private val loop4 = InetAddress.getByName("127.0.0.1")
    private val ipv6 = InetAddress.getByName("2001:db8::1")
    private val loop6 = InetAddress.getByName("::1")
    private val link6 = InetAddress.getByName("fe80::1")

    @Test
    fun serviceTypesHaveTwoLabels() {
        assertEquals("_adb-tls-pairing._tcp", AdbMdnsDiscovery.PAIRING_SERVICE)
        assertEquals("_adb-tls-connect._tcp", AdbMdnsDiscovery.CONNECT_SERVICE)
    }

    @Test
    fun selectsOnlyLocalAddressesIncludingLoopback() {
        for (address in listOf(ipv4, ipv6, link6)) {
            assertEquals(address, AdbMdnsDiscovery.selectLocalHost(listOf(address), listOf(address)))
            assertNull(AdbMdnsDiscovery.selectLocalHost(listOf(address), emptyList()))
        }
        for (address in listOf(loop4, loop6)) {
            assertEquals(address, AdbMdnsDiscovery.selectLocalHost(listOf(address), emptyList()))
        }
        assertNull(AdbMdnsDiscovery.selectLocalHost(emptyList(), listOf(ipv4)))
    }

    @Test
    fun addressPriorityIsIndependentOfDiscoveryOrder() {
        val priority = listOf(ipv4, loop4, ipv6, loop6, link6)
        for (index in priority.indices) {
            val candidates = priority.drop(index).reversed()
            assertEquals(priority[index], AdbMdnsDiscovery.selectLocalHost(candidates, priority))
        }
    }

    @Test
    fun scopedAddressesMatchLocalInterfaceBytes() {
        val scoped = Inet6Address.getByAddress(null, link6.address, 7)
        assertEquals(scoped, AdbMdnsDiscovery.selectLocalHost(listOf(scoped), listOf(link6)))
    }

    @Test
    fun formattingPreservesOnlyLinkLocalScopes() {
        val global = Inet6Address.getByAddress(null, ipv6.address, 7)
        val link = Inet6Address.getByAddress(null, link6.address, 7)
        val loop = Inet6Address.getByAddress(null, loop6.address, 7)
        assertEquals(global.hostAddress!!.substringBefore('%'), AdbMdnsDiscovery.formatHostAddress(global))
        assertEquals(link.hostAddress, AdbMdnsDiscovery.formatHostAddress(link))
        assertEquals(loop.hostAddress!!.substringBefore('%'), AdbMdnsDiscovery.formatHostAddress(loop))
        assertEquals("127.0.0.1", AdbMdnsDiscovery.formatHostAddress(loop4))
    }

    @Test
    fun detectsBoundPortWithoutConnecting() {
        val port =
            ServerSocket(0, 1, loop4).use { server ->
                assertTrue(AdbMdnsDiscovery.isLocalPortBound(loop4, server.localPort))
                server.localPort
            }
        assertFalse(AdbMdnsDiscovery.isLocalPortBound(loop4, port))
        for (invalid in listOf(-1, 0, 65536)) {
            assertFalse(AdbMdnsDiscovery.isLocalPortBound(loop4, invalid))
        }
    }
}
