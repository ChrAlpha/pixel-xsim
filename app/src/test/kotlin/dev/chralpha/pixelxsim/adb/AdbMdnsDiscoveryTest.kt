package dev.chralpha.pixelxsim.adb

import android.net.nsd.NsdManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.net.Inet6Address
import java.net.InetAddress
import java.net.ServerSocket

@OptIn(ExperimentalCoroutinesApi::class)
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

    @Test
    fun missingPermissionNeverAcquiresLockOrStartsDiscovery() =
        runTest {
            val driver = FakeDriver().apply { permission = false }
            assertEquals(listOf(DiscoveryEvent.PermissionDenied), AdbMdnsDiscovery(driver).observe("connect").toList())
            assertEquals(0, driver.starts)
            assertEquals(0, driver.acquired)
        }

    @Test
    fun updatesDeduplicateAndServiceLossClearsEndpoint() =
        runTest {
            val driver = FakeDriver()
            val events = mutableListOf<DiscoveryEvent>()
            val job = backgroundScope.launch { AdbMdnsDiscovery(driver).observe("connect").toList(events) }
            runCurrent()
            val first = FakeService("one", ResolvedEndpoint("127.0.0.1", 37001))
            driver.discovery.found(first)
            driver.callbacks.getValue("one").updated(first)
            runCurrent()
            val second = first.copy(endpoint = ResolvedEndpoint("127.0.0.1", 37002))
            driver.callbacks.getValue("one").updated(second)
            driver.callbacks.getValue("one").updated(second)
            runCurrent()
            driver.discovery.lost(second)
            runCurrent()
            assertEquals(
                listOf(
                    DiscoveryEvent.Endpoint(first.endpoint),
                    DiscoveryEvent.Endpoint(second.endpoint),
                    DiscoveryEvent.Endpoint(null),
                ),
                events,
            )
            assertEquals(1, driver.unregistered)
            job.cancel()
            runCurrent()
            assertEquals(1, driver.stops)
            assertEquals(1, driver.released)
        }

    @Test
    fun transientCallbackFailureOnlyRemovesAffectedService() =
        runTest {
            val driver = FakeDriver()
            val events = mutableListOf<DiscoveryEvent>()
            backgroundScope.launch { AdbMdnsDiscovery(driver).observe("connect").toList(events) }
            runCurrent()
            val first = FakeService("one", ResolvedEndpoint("127.0.0.1", 37001))
            val second = FakeService("two", ResolvedEndpoint("127.0.0.1", 37002))
            for (service in listOf(first, second)) {
                driver.discovery.found(service)
                driver.callbacks.getValue(service.name).updated(service)
                runCurrent()
            }
            driver.callbacks.getValue("two").failed(NsdManager.FAILURE_INTERNAL_ERROR)
            runCurrent()
            assertEquals(DiscoveryEvent.Endpoint(first.endpoint), events.last())
            val third = FakeService("three", ResolvedEndpoint("127.0.0.1", 37003))
            driver.discovery.found(third)
            driver.callbacks.getValue("three").updated(third)
            runCurrent()
            assertEquals(DiscoveryEvent.Endpoint(third.endpoint), events.last())
            assertEquals(0, driver.stops)
        }

    @Test
    fun legacyResolveFailureReleasesQueueForNextService() =
        runTest {
            val driver = FakeDriver(updates = false)
            val events = mutableListOf<DiscoveryEvent>()
            backgroundScope.launch { AdbMdnsDiscovery(driver).observe("connect").toList(events) }
            runCurrent()
            val first = FakeService("one", null)
            val second = FakeService("two", ResolvedEndpoint("127.0.0.1", 37002))
            driver.discovery.found(first)
            driver.discovery.found(second)
            assertEquals(listOf("one"), driver.resolved)
            driver.callbacks.getValue("one").failed(NsdManager.FAILURE_ALREADY_ACTIVE)
            assertEquals(listOf("one", "two"), driver.resolved)
            driver.callbacks.getValue("two").updated(second)
            runCurrent()
            assertEquals(listOf(DiscoveryEvent.Endpoint(second.endpoint)), events)
            assertEquals(0, driver.stops)
        }

    @Test
    fun permissionErrorsAndRevocationTerminateModernAndLegacySessions() =
        runTest {
            for (updates in listOf(true, false)) {
                for (revoked in listOf(true, false)) {
                    val driver = FakeDriver(updates)
                    val events = mutableListOf<DiscoveryEvent>()
                    val job = backgroundScope.launch { AdbMdnsDiscovery(driver).observe("connect").toList(events) }
                    runCurrent()
                    val service = FakeService("one", ResolvedEndpoint("127.0.0.1", 37001))
                    driver.discovery.found(service)
                    driver.permission = !revoked
                    driver.callbacks
                        .getValue(
                            "one",
                        ).failed(
                            if (revoked) NsdManager.FAILURE_INTERNAL_ERROR else NsdManager.FAILURE_PERMISSION_DENIED,
                        )
                    runCurrent()
                    assertEquals(listOf(DiscoveryEvent.PermissionDenied), events)
                    assertTrue(job.isCompleted)
                    assertEquals(1, driver.stops)
                    assertEquals(1, driver.released)
                }
            }
        }

    @Test
    fun cancellationStopsDiscoveryUnregistersCallbacksAndReleasesLock() =
        runTest {
            val driver = FakeDriver()
            val job = backgroundScope.launch { AdbMdnsDiscovery(driver).observe("connect").toList() }
            runCurrent()
            driver.discovery.found(FakeService("one", null))
            driver.discovery.found(FakeService("two", null))
            job.cancel()
            runCurrent()
            assertEquals(1, driver.stops)
            assertEquals(2, driver.unregistered)
            assertEquals(1, driver.released)
            assertTrue(driver.callbacks.isEmpty())
        }

    @Test
    fun discoverReturnsImmediatelyOnTerminalEvents() =
        runTest {
            for (error in listOf(NsdManager.FAILURE_PERMISSION_DENIED, NsdManager.FAILURE_INTERNAL_ERROR)) {
                val driver = FakeDriver()
                val result = async { AdbMdnsDiscovery(driver).discover("connect", 60000) }
                runCurrent()
                driver.discovery.failed(error)
                runCurrent()
                assertTrue(result.isCompleted)
                assertNull(result.await())
                assertEquals(0L, testScheduler.currentTime)
                assertEquals(1, driver.released)
            }
            val denied = FakeDriver().apply { permission = false }
            assertNull(AdbMdnsDiscovery(denied).discover("connect", 60000))
            assertEquals(0L, testScheduler.currentTime)
        }

    private data class FakeService(
        override val name: String,
        val endpoint: ResolvedEndpoint?,
    ) : NsdDriver.Service

    private class FakeDriver(
        updates: Boolean = true,
    ) : NsdDriver {
        override val supportsUpdates = updates
        var permission = true
        var acquired = 0
        var released = 0
        var starts = 0
        var stops = 0
        var unregistered = 0
        lateinit var discovery: NsdDriver.DiscoveryListener
        val callbacks = mutableMapOf<String, NsdDriver.ServiceListener>()
        val resolved = mutableListOf<String>()

        override fun hasPermission() = permission

        override fun isPermissionFailure(errorCode: Int) =
            !permission || errorCode == NsdManager.FAILURE_PERMISSION_DENIED

        override fun acquireMulticastLock(): Closeable {
            acquired++
            return Closeable { released++ }
        }

        override fun startDiscovery(
            serviceType: String,
            listener: NsdDriver.DiscoveryListener,
        ) {
            starts++
            discovery = listener
        }

        override fun stopDiscovery(listener: NsdDriver.DiscoveryListener) {
            stops++
        }

        override fun register(
            service: NsdDriver.Service,
            listener: NsdDriver.ServiceListener,
        ) {
            callbacks[service.name] =
                listener
        }

        override fun unregister(listener: NsdDriver.ServiceListener) {
            unregistered++
            callbacks.entries.removeAll { it.value === listener }
        }

        override fun resolve(
            service: NsdDriver.Service,
            listener: NsdDriver.ServiceListener,
        ) {
            resolved += service.name
            callbacks[service.name] = listener
        }

        override fun endpoint(service: NsdDriver.Service) = (service as FakeService).endpoint

        override fun close() = Unit
    }
}
