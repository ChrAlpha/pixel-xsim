package dev.chralpha.pixelxsim.adb

import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.DiscoveryRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import dev.chralpha.pixelxsim.ui.PermissionPolicy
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
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.Executors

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

class AdbMdnsDiscovery(
    context: Context,
) : Closeable {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()

    override fun close() {
        executor.shutdownNow()
    }

    private fun hasLocalNetworkPermission(): Boolean =
        PermissionPolicy.hasLocalNetworkPermission(Build.VERSION.SDK_INT) {
            appContext.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    fun observe(serviceType: String): Flow<DiscoveryEvent> =
        callbackFlow {
            if (!hasLocalNetworkPermission()) {
                trySend(DiscoveryEvent.PermissionDenied)
                close()
                return@callbackFlow
            }
            val nsd = appContext.getSystemService(NsdManager::class.java)
            val wifi = appContext.getSystemService(WifiManager::class.java)
            val lock =
                runCatching {
                    wifi?.createMulticastLock("pixel-xsim-mdns")?.apply { setReferenceCounted(false) }
                }.getOrNull()
            runCatching { lock?.acquire() }
            val monitor = Any()
            var active = true
            var discoveryRequested = false
            val endpoints = linkedMapOf<String, ResolvedEndpoint>()
            val callbacks = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
            val pending = mutableMapOf<String, NsdServiceInfo>()
            val queue = ArrayDeque<NsdServiceInfo>()
            var resolving = false
            var lastEndpoint: ResolvedEndpoint? = null

            fun emitEndpoint() {
                val endpoint = endpoints.values.lastOrNull()
                if (endpoint != lastEndpoint) {
                    lastEndpoint = endpoint
                    trySend(DiscoveryEvent.Endpoint(endpoint))
                }
            }

            fun isPermissionFailure(errorCode: Int): Boolean =
                (Build.VERSION.SDK_INT >= 37 && errorCode == NsdManager.FAILURE_PERMISSION_DENIED) ||
                    !hasLocalNetworkPermission()

            fun fail(errorCode: Int) {
                active = false
                trySend(
                    if (isPermissionFailure(errorCode)) {
                        DiscoveryEvent.PermissionDenied
                    } else {
                        DiscoveryEvent.Failed(errorCode)
                    },
                )
                close()
            }

            @Suppress("DEPRECATION")
            fun resolve(info: NsdServiceInfo) {
                val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
                val localAddresses =
                    runCatching {
                        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap {
                            runCatching { it.inetAddresses.toList() }.getOrDefault(emptyList())
                        }
                    }.getOrDefault(emptyList())
                val host = selectLocalHost(addresses, localAddresses)
                val endpoint =
                    host?.takeIf { isLocalPortBound(it, info.port) }?.let { address ->
                        formatHostAddress(address)?.let { ResolvedEndpoint(it, info.port) }
                    }
                endpoints.remove(info.serviceName)
                if (endpoint != null) endpoints[info.serviceName] = endpoint
                emitEndpoint()
            }

            fun resolveNext() {
                if (!active || resolving || queue.isEmpty()) return
                val info = queue.removeFirst()
                if (pending[info.serviceName] !== info) {
                    resolveNext()
                    return
                }
                resolving = true
                val listener =
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(
                            serviceInfo: NsdServiceInfo,
                            errorCode: Int,
                        ) {
                            synchronized(monitor) {
                                if (!active) return
                                if (pending[info.serviceName] === info) pending.remove(info.serviceName)
                                resolving = false
                                if (isPermissionFailure(errorCode)) {
                                    fail(errorCode)
                                } else {
                                    // Already-active failures also release this queue slot. Never spin on a busy resolver.
                                    resolveNext()
                                }
                            }
                        }

                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            synchronized(monitor) {
                                if (!active) return
                                if (pending[info.serviceName] === info) {
                                    pending.remove(info.serviceName)
                                    resolve(serviceInfo)
                                }
                                resolving = false
                                resolveNext()
                            }
                        }
                    }
                try {
                    @Suppress("DEPRECATION")
                    nsd.resolveService(info, listener)
                } catch (_: SecurityException) {
                    active = false
                    trySend(DiscoveryEvent.PermissionDenied)
                    close()
                } catch (_: Exception) {
                    synchronized(monitor) {
                        if (pending[info.serviceName] === info) pending.remove(info.serviceName)
                        resolving = false
                        if (!hasLocalNetworkPermission()) {
                            fail(NsdManager.FAILURE_INTERNAL_ERROR)
                        } else {
                            resolveNext()
                        }
                    }
                }
            }

            val listener =
                object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(type: String) = Unit

                    override fun onDiscoveryStopped(type: String) = Unit

                    override fun onStopDiscoveryFailed(
                        type: String,
                        errorCode: Int,
                    ) = Unit

                    override fun onStartDiscoveryFailed(
                        type: String,
                        errorCode: Int,
                    ) {
                        synchronized(monitor) {
                            if (!active) return
                            discoveryRequested = false
                            fail(errorCode)
                        }
                    }

                    override fun onServiceLost(info: NsdServiceInfo) {
                        synchronized(monitor) {
                            if (!active) return
                            if (Build.VERSION.SDK_INT >= 34) {
                                callbacks
                                    .remove(
                                        info.serviceName,
                                    )?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
                            }
                            pending.remove(info.serviceName)
                            endpoints.remove(info.serviceName)
                            emitEndpoint()
                        }
                    }

                    override fun onServiceFound(info: NsdServiceInfo) {
                        synchronized(monitor) {
                            if (!active) return
                            if (Build.VERSION.SDK_INT >= 34) {
                                val name = info.serviceName
                                if (callbacks.containsKey(name)) return
                                val callback =
                                    object : NsdManager.ServiceInfoCallback {
                                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                                            synchronized(monitor) {
                                                if (!active || callbacks[name] !== this) return
                                                callbacks.remove(name)
                                                if (isPermissionFailure(errorCode)) {
                                                    fail(errorCode)
                                                } else {
                                                    endpoints.remove(name)
                                                    emitEndpoint()
                                                }
                                            }
                                        }

                                        override fun onServiceUpdated(updated: NsdServiceInfo) {
                                            synchronized(monitor) {
                                                if (active && callbacks[name] === this) resolve(updated)
                                            }
                                        }

                                        override fun onServiceLost() {
                                            synchronized(monitor) {
                                                if (!active || callbacks[name] !== this) return
                                                endpoints.remove(name)
                                                emitEndpoint()
                                            }
                                        }

                                        override fun onServiceInfoCallbackUnregistered() = Unit
                                    }
                                callbacks[name] = callback
                                try {
                                    nsd.registerServiceInfoCallback(info, executor, callback)
                                } catch (_: SecurityException) {
                                    active = false
                                    trySend(DiscoveryEvent.PermissionDenied)
                                    close()
                                } catch (_: Exception) {
                                    callbacks.remove(name)
                                    endpoints.remove(name)
                                    emitEndpoint()
                                    if (!hasLocalNetworkPermission()) {
                                        fail(NsdManager.FAILURE_INTERNAL_ERROR)
                                    }
                                }
                            } else if (!pending.containsKey(info.serviceName)) {
                                pending[info.serviceName] = info
                                queue.addLast(info)
                                resolveNext()
                            }
                        }
                    }
                }
            synchronized(monitor) {
                try {
                    discoveryRequested = true
                    if (Build.VERSION.SDK_INT >= 37) {
                        val request =
                            DiscoveryRequest
                                .Builder(
                                    serviceType,
                                ).setFlags(DiscoveryRequest.FLAG_NO_PICKER)
                                .build()
                        nsd.discoverServices(request, executor, listener)
                    } else {
                        nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                    }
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
                        runCatching { nsd.stopServiceDiscovery(listener) }
                    }
                    if (Build.VERSION.SDK_INT >= 34) {
                        callbacks.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
                    }
                    callbacks.clear()
                    pending.clear()
                    queue.clear()
                    runCatching { if (lock?.isHeld == true) lock.release() }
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
