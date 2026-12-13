package dev.chralpha.pixelxsim.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Executors

data class ResolvedEndpoint(
    val host: String,
    val port: Int,
)

class AdbMdnsDiscovery(
    context: Context,
) : Closeable {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val executor = Executors.newSingleThreadExecutor()

    override fun close() {
        executor.shutdownNow()
    }

    suspend fun discover(
        serviceType: String,
        timeoutMs: Long = 15_000L,
    ): ResolvedEndpoint? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val lock = wifi.createMulticastLock("pixel-xsim-mdns")
                runCatching { lock.acquire() }
                val pending = mutableSetOf<NsdServiceInfo>()
                val resolveQueue = ArrayDeque<NsdServiceInfo>()
                val callbacks = mutableListOf<NsdManager.ServiceInfoCallback>()
                var resolvingOldService = false
                val listener =
                    object : NsdManager.DiscoveryListener {
                        override fun onDiscoveryStarted(type: String) = Unit

                        override fun onDiscoveryStopped(type: String) = Unit

                        override fun onStartDiscoveryFailed(
                            type: String,
                            errorCode: Int,
                        ) = finish(null)

                        override fun onStopDiscoveryFailed(
                            type: String,
                            errorCode: Int,
                        ) = Unit

                        override fun onServiceLost(info: NsdServiceInfo) = Unit

                        override fun onServiceFound(info: NsdServiceInfo) {
                            if (Build.VERSION.SDK_INT >= 34) {
                                val callback =
                                    object : NsdManager.ServiceInfoCallback {
                                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit

                                        override fun onServiceUpdated(updated: NsdServiceInfo) = resolve(updated)

                                        override fun onServiceLost() = Unit

                                        override fun onServiceInfoCallbackUnregistered() = Unit
                                    }
                                synchronized(callbacks) { callbacks += callback }
                                nsd.registerServiceInfoCallback(info, executor, callback)
                            } else {
                                synchronized(pending) {
                                    if (pending.add(info)) {
                                        resolveQueue.addLast(info)
                                        resolveNextOldService()
                                    }
                                }
                            }
                        }

                        private fun resolveNextOldService() {
                            if (resolvingOldService || resolveQueue.isEmpty()) return
                            val info = resolveQueue.removeFirst()
                            resolvingOldService = true
                            @Suppress("DEPRECATION")
                            nsd.resolveService(
                                info,
                                object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(
                                        serviceInfo: NsdServiceInfo,
                                        errorCode: Int,
                                    ) {
                                        synchronized(pending) {
                                            pending.remove(info)
                                            resolvingOldService = false
                                            resolveNextOldService()
                                        }
                                    }

                                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                                        synchronized(pending) {
                                            pending.remove(info)
                                            resolvingOldService = false
                                            resolveNextOldService()
                                        }
                                        resolve(serviceInfo)
                                    }
                                },
                            )
                        }

                        @Suppress("DEPRECATION")
                        private fun resolve(info: NsdServiceInfo) {
                            val addresses =
                                if (Build.VERSION.SDK_INT >=
                                    34
                                ) {
                                    info.hostAddresses
                                } else {
                                    listOfNotNull(info.host)
                                }
                            val localAddresses =
                                NetworkInterface
                                    .getNetworkInterfaces()
                                    .toList()
                                    .flatMap { network ->
                                        network.inetAddresses.toList().filterNot {
                                            it.isLoopbackAddress ||
                                                it.isLinkLocalAddress
                                        }
                                    }.toSet()
                            val host =
                                addresses
                                    .filter { it in localAddresses }
                                    .sortedBy { if (it is Inet4Address) 0 else 1 }
                                    .firstOrNull() ?: return
                            if (!isListening(host, info.port)) return
                            finish(ResolvedEndpoint(host.hostAddress ?: return, info.port))
                        }

                        private fun finish(endpoint: ResolvedEndpoint?) {
                            if (!continuation.isActive) return
                            runCatching { nsd.stopServiceDiscovery(this) }
                            synchronized(callbacks) {
                                callbacks.forEach(::unregisterCallback)
                                callbacks.clear()
                            }
                            runCatching { lock.release() }
                            if (endpoint != null) continuation.resume(endpoint) { _, _, _ -> }
                        }
                    }
                continuation.invokeOnCancellation {
                    runCatching { nsd.stopServiceDiscovery(listener) }
                    synchronized(callbacks) {
                        callbacks.forEach(::unregisterCallback)
                        callbacks.clear()
                    }
                    runCatching { if (lock.isHeld) lock.release() }
                }
                runCatching { nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
                    .onFailure { if (continuation.isActive) continuation.resume(null) { _, _, _ -> } }
            }
        }

    private fun isListening(
        host: InetAddress,
        port: Int,
    ): Boolean =
        runCatching {
            Socket().use { it.connect(InetSocketAddress(host, port), 300) }
            true
        }.getOrDefault(false)

    private fun unregisterCallback(callback: Any) {
        runCatching {
            NsdManager::class.java
                .getMethod(
                    "unregisterServiceInfoCallback",
                    Class.forName("android.net.nsd.NsdManager\$ServiceInfoCallback"),
                ).invoke(nsd, callback)
        }
    }

    companion object {
        const val PAIRING_SERVICE = "_adb-tls-pairing._tcp."
        const val CONNECT_SERVICE = "_adb-tls-connect._tcp."
    }
}
