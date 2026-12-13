package dev.chralpha.pixelxsim.adb

import android.content.Context
import android.net.nsd.NsdManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.net.BindException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

data class ResolvedEndpoint(
    val host: String,
    val port: Int,
)

sealed interface DiscoveryEvent {
    data class Endpoint(
        val endpoint: ResolvedEndpoint?,
    ) : DiscoveryEvent

    data object PermissionDenied : DiscoveryEvent

    data class Failed(
        val errorCode: Int,
    ) : DiscoveryEvent
}

class AdbMdnsDiscovery internal constructor(
    private val driver: NsdDriver,
) : Closeable {
    constructor(context: Context) : this(AndroidNsdDriver(context))

    override fun close() = driver.close()

    fun observe(serviceType: String): Flow<DiscoveryEvent> =
        callbackFlow {
            if (!driver.hasPermission()) {
                trySend(DiscoveryEvent.PermissionDenied)
                close()
                return@callbackFlow
            }
            val lock = driver.acquireMulticastLock()
            val monitor = Any()
            var active = true
            var discoveryRequested = false
            val endpoints = linkedMapOf<String, ResolvedEndpoint>()
            val callbacks = mutableMapOf<String, NsdDriver.ServiceListener>()
            val pending = mutableMapOf<String, NsdDriver.Service>()
            val queue = ArrayDeque<NsdDriver.Service>()
            var resolving = false
            var lastEndpoint: ResolvedEndpoint? = null

            fun emitEndpoint() {
                val endpoint = endpoints.values.lastOrNull()
                if (endpoint != lastEndpoint) {
                    lastEndpoint = endpoint
                    trySend(DiscoveryEvent.Endpoint(endpoint))
                }
            }

            fun fail(errorCode: Int) {
                active = false
                trySend(
                    if (driver.isPermissionFailure(errorCode)) {
                        DiscoveryEvent.PermissionDenied
                    } else {
                        DiscoveryEvent.Failed(errorCode)
                    },
                )
                close()
            }

            fun resolve(info: NsdDriver.Service) {
                val endpoint = driver.endpoint(info)
                endpoints.remove(info.name)
                if (endpoint != null) endpoints[info.name] = endpoint
                emitEndpoint()
            }

            fun resolveNext() {
                if (!active || resolving || queue.isEmpty()) return
                val info = queue.removeFirst()
                if (pending[info.name] !== info) {
                    resolveNext()
                    return
                }
                resolving = true
                val listener =
                    object : NsdDriver.ServiceListener {
                        override fun lost() = Unit

                        override fun failed(errorCode: Int) {
                            synchronized(monitor) {
                                if (!active) return
                                if (pending[info.name] === info) pending.remove(info.name)
                                resolving = false
                                if (driver.isPermissionFailure(errorCode)) {
                                    fail(errorCode)
                                } else {
                                    endpoints.remove(info.name)
                                    emitEndpoint()
                                    resolveNext()
                                }
                            }
                        }

                        override fun updated(service: NsdDriver.Service) {
                            synchronized(monitor) {
                                if (!active) return
                                if (pending[info.name] === info) {
                                    pending.remove(info.name)
                                    resolve(service)
                                }
                                resolving = false
                                resolveNext()
                            }
                        }
                    }
                try {
                    driver.resolve(info, listener)
                } catch (_: SecurityException) {
                    active = false
                    trySend(DiscoveryEvent.PermissionDenied)
                    close()
                } catch (_: Exception) {
                    synchronized(monitor) {
                        if (pending[info.name] === info) pending.remove(info.name)
                        resolving = false
                        if (!driver.hasPermission()) {
                            fail(NsdManager.FAILURE_INTERNAL_ERROR)
                        } else {
                            endpoints.remove(info.name)
                            emitEndpoint()
                            resolveNext()
                        }
                    }
                }
            }

            val listener =
                object : NsdDriver.DiscoveryListener {
                    override fun failed(errorCode: Int) {
                        synchronized(monitor) {
                            if (!active) return
                            discoveryRequested = false
                            fail(errorCode)
                        }
                    }

                    override fun lost(service: NsdDriver.Service) {
                        synchronized(monitor) {
                            if (!active) return
                            if (driver.supportsUpdates) {
                                callbacks
                                    .remove(
                                        service.name,
                                    )?.let { runCatching { driver.unregister(it) } }
                            }
                            pending.remove(service.name)
                            endpoints.remove(service.name)
                            emitEndpoint()
                        }
                    }

                    override fun found(service: NsdDriver.Service) {
                        synchronized(monitor) {
                            if (!active) return
                            if (driver.supportsUpdates) {
                                val name = service.name
                                if (callbacks.containsKey(name)) return
                                val callback =
                                    object : NsdDriver.ServiceListener {
                                        override fun failed(errorCode: Int) {
                                            synchronized(monitor) {
                                                if (!active || callbacks[name] !== this) return
                                                callbacks.remove(name)
                                                if (driver.isPermissionFailure(errorCode)) {
                                                    fail(errorCode)
                                                } else {
                                                    endpoints.remove(name)
                                                    emitEndpoint()
                                                }
                                            }
                                        }

                                        override fun updated(service: NsdDriver.Service) {
                                            synchronized(monitor) {
                                                if (active && callbacks[name] === this) resolve(service)
                                            }
                                        }

                                        override fun lost() {
                                            synchronized(monitor) {
                                                if (!active || callbacks[name] !== this) return
                                                endpoints.remove(name)
                                                emitEndpoint()
                                            }
                                        }
                                    }
                                callbacks[name] = callback
                                try {
                                    driver.register(service, callback)
                                } catch (_: SecurityException) {
                                    active = false
                                    trySend(DiscoveryEvent.PermissionDenied)
                                    close()
                                } catch (_: Exception) {
                                    callbacks.remove(name)
                                    endpoints.remove(name)
                                    emitEndpoint()
                                    if (!driver.hasPermission()) {
                                        fail(NsdManager.FAILURE_INTERNAL_ERROR)
                                    }
                                }
                            } else if (!pending.containsKey(service.name)) {
                                pending[service.name] = service
                                queue.addLast(service)
                                resolveNext()
                            }
                        }
                    }
                }
            synchronized(monitor) {
                try {
                    discoveryRequested = true
                    driver.startDiscovery(serviceType, listener)
                } catch (_: SecurityException) {
                    active = false
                    discoveryRequested = false
                    trySend(DiscoveryEvent.PermissionDenied)
                    close()
                } catch (_: Exception) {
                    discoveryRequested = false
                    fail(NsdManager.FAILURE_INTERNAL_ERROR)
                }
            }
            awaitClose {
                synchronized(monitor) {
                    active = false
                    if (discoveryRequested) {
                        discoveryRequested = false
                        runCatching { driver.stopDiscovery(listener) }
                    }
                    if (driver.supportsUpdates) {
                        callbacks.values.forEach { runCatching { driver.unregister(it) } }
                    }
                    callbacks.clear()
                    pending.clear()
                    queue.clear()
                    runCatching { lock.close() }
                }
            }
        }

    suspend fun discover(
        serviceType: String,
        timeoutMs: Long = 15_000L,
    ): ResolvedEndpoint? =
        withTimeoutOrNull(timeoutMs) {
            val event = observe(serviceType).firstOrNull { it !is DiscoveryEvent.Endpoint || it.endpoint != null }
            (event as? DiscoveryEvent.Endpoint)?.endpoint
        }

    companion object {
        const val PAIRING_SERVICE = "_adb-tls-pairing._tcp"
        const val CONNECT_SERVICE = "_adb-tls-connect._tcp"

        internal fun selectLocalHost(
            candidates: List<InetAddress>,
            localInterfaces: List<InetAddress>,
        ): InetAddress? =
            candidates
                .filter { candidate ->
                    candidate.isLoopbackAddress ||
                        localInterfaces.any { it.address.contentEquals(candidate.address) }
                }.minByOrNull {
                    when {
                        it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress -> 0
                        it is Inet4Address && it.isLoopbackAddress -> 1
                        it !is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress -> 2
                        it !is Inet4Address && it.isLoopbackAddress -> 3
                        else -> 4
                    }
                }

        internal fun formatHostAddress(address: InetAddress): String? =
            address.hostAddress?.let { if (address.isLinkLocalAddress) it else it.substringBefore('%') }

        internal fun isLocalPortBound(
            host: InetAddress,
            port: Int,
        ): Boolean {
            if (port !in 1..65535) return false

            fun bind(address: InetAddress): Boolean =
                ServerSocket().use {
                    it.reuseAddress = false
                    it.bind(InetSocketAddress(address, port), 1)
                    false
                }
            return try {
                bind(host)
            } catch (_: BindException) {
                true
            } catch (_: SecurityException) {
                false
            } catch (_: IOException) {
                if (host.isLoopbackAddress) return false
                try {
                    bind(InetAddress.getByName("127.0.0.1"))
                } catch (_: BindException) {
                    true
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
        }
    }
}
