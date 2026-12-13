package dev.chralpha.pixelxsim.adb

import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.DiscoveryRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import dev.chralpha.pixelxsim.ui.PermissionPolicy
import java.io.Closeable
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

internal interface NsdDriver : Closeable {
    interface Service {
        val name: String
    }

    interface DiscoveryListener {
        fun found(service: Service)

        fun lost(service: Service)

        fun failed(errorCode: Int)
    }

    interface ServiceListener {
        fun updated(service: Service)

        fun lost()

        fun failed(errorCode: Int)
    }

    val supportsUpdates: Boolean

    fun hasPermission(): Boolean

    fun isPermissionFailure(errorCode: Int): Boolean

    fun acquireMulticastLock(): Closeable

    fun startDiscovery(
        serviceType: String,
        listener: DiscoveryListener,
    )

    fun stopDiscovery(listener: DiscoveryListener)

    fun register(
        service: Service,
        listener: ServiceListener,
    )

    fun unregister(listener: ServiceListener)

    fun resolve(
        service: Service,
        listener: ServiceListener,
    )

    fun endpoint(service: Service): ResolvedEndpoint?
}

internal class AndroidNsdDriver(
    context: Context,
) : NsdDriver {
    private val context = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    private val nsd by lazy { this.context.getSystemService(NsdManager::class.java) }
    private val discoveries = ConcurrentHashMap<NsdDriver.DiscoveryListener, NsdManager.DiscoveryListener>()
    private val callbacks = ConcurrentHashMap<NsdDriver.ServiceListener, Any>()
    override val supportsUpdates: Boolean get() = Build.VERSION.SDK_INT >= 34

    private class AndroidService(
        val info: NsdServiceInfo,
    ) : NsdDriver.Service {
        override val name: String get() = info.serviceName
    }

    override fun hasPermission(): Boolean =
        PermissionPolicy.hasLocalNetworkPermission(Build.VERSION.SDK_INT) {
            context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    override fun isPermissionFailure(errorCode: Int): Boolean =
        (Build.VERSION.SDK_INT >= 37 && errorCode == NsdManager.FAILURE_PERMISSION_DENIED) || !hasPermission()

    override fun acquireMulticastLock(): Closeable {
        val lock =
            runCatching {
                context.getSystemService(WifiManager::class.java)?.createMulticastLock("pixel-xsim-mdns")?.apply {
                    setReferenceCounted(false)
                }
            }.getOrNull()
        runCatching { lock?.acquire() }
        return Closeable { runCatching { if (lock?.isHeld == true) lock.release() } }
    }

    override fun startDiscovery(
        serviceType: String,
        listener: NsdDriver.DiscoveryListener,
    ) {
        val callback =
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
                    discoveries.remove(listener)
                    listener.failed(errorCode)
                }

                override fun onServiceFound(info: NsdServiceInfo) {
                    listener.found(AndroidService(info))
                }

                override fun onServiceLost(info: NsdServiceInfo) {
                    listener.lost(AndroidService(info))
                }
            }
        discoveries[listener] = callback
        try {
            if (Build.VERSION.SDK_INT >= 37) {
                val request = DiscoveryRequest.Builder(serviceType).setFlags(DiscoveryRequest.FLAG_NO_PICKER).build()
                nsd.discoverServices(request, executor, callback)
            } else {
                nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, callback)
            }
        } catch (failure: Exception) {
            discoveries.remove(listener)
            throw failure
        }
    }

    override fun stopDiscovery(listener: NsdDriver.DiscoveryListener) {
        discoveries.remove(listener)?.let { nsd.stopServiceDiscovery(it) }
    }

    override fun register(
        service: NsdDriver.Service,
        listener: NsdDriver.ServiceListener,
    ) {
        if (Build.VERSION.SDK_INT >= 34) {
            val callback =
                object : NsdManager.ServiceInfoCallback {
                    override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                        callbacks.remove(listener)
                        listener.failed(errorCode)
                    }

                    override fun onServiceUpdated(info: NsdServiceInfo) {
                        listener.updated(AndroidService(info))
                    }

                    override fun onServiceLost() {
                        listener.lost()
                    }

                    override fun onServiceInfoCallbackUnregistered() = Unit
                }
            callbacks[listener] = callback
            try {
                nsd.registerServiceInfoCallback((service as AndroidService).info, executor, callback)
            } catch (failure: Exception) {
                callbacks.remove(listener)
                throw failure
            }
        } else {
            error("Service updates require API 34")
        }
    }

    override fun unregister(listener: NsdDriver.ServiceListener) {
        if (Build.VERSION.SDK_INT >= 34) {
            callbacks.remove(listener)?.let { nsd.unregisterServiceInfoCallback(it as NsdManager.ServiceInfoCallback) }
        } else {
            error("Service updates require API 34")
        }
    }

    @Suppress("DEPRECATION")
    override fun resolve(
        service: NsdDriver.Service,
        listener: NsdDriver.ServiceListener,
    ) {
        nsd.resolveService(
            (service as AndroidService).info,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(
                    info: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    listener.failed(errorCode)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    listener.updated(AndroidService(info))
                }
            },
        )
    }

    @Suppress("DEPRECATION")
    override fun endpoint(service: NsdDriver.Service): ResolvedEndpoint? {
        val info = (service as AndroidService).info
        val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        val local =
            runCatching {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().flatMap {
                    runCatching { it.inetAddresses.toList() }.getOrDefault(emptyList())
                }
            }.getOrDefault(emptyList())
        return AdbMdnsDiscovery
            .selectLocalHost(addresses, local)
            ?.takeIf { AdbMdnsDiscovery.isLocalPortBound(it, info.port) }
            ?.let { AdbMdnsDiscovery.formatHostAddress(it) }
            ?.let { ResolvedEndpoint(it, info.port) }
    }

    override fun close() {
        executor.shutdownNow()
    }
}
