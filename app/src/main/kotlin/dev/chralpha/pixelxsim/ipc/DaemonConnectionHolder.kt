package dev.chralpha.pixelxsim.ipc

import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import dev.chralpha.pixelxsim.daemon.IXsimDaemon
import dev.chralpha.pixelxsim.daemon.XsimContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket

sealed interface DaemonConnectionState {
    data object Disconnected : DaemonConnectionState

    data object Connecting : DaemonConnectionState

    data class Connected(
        val daemon: IXsimDaemon,
        val pid: Int,
        val uid: Int,
        val versionCode: Int,
        val startTimeMs: Long,
    ) : DaemonConnectionState
}

object DaemonConnectionHolder {
    val clientToken = Binder()
    private val mutableState = MutableStateFlow<DaemonConnectionState>(DaemonConnectionState.Disconnected)
    val state: StateFlow<DaemonConnectionState> = mutableState.asStateFlow()
    private var deliveredBinder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null

    @Synchronized
    fun onBinderDelivered(binder: IBinder) {
        val daemon = IXsimDaemon.Stub.asInterface(binder) ?: throw RemoteException("Invalid daemon Binder")
        deathRecipient?.let { deliveredBinder?.unlinkToDeath(it, 0) }
        val recipient =
            IBinder.DeathRecipient {
                synchronized(this) {
                    if (deliveredBinder === binder) {
                        deliveredBinder = null
                        deathRecipient = null
                        mutableState.value = DaemonConnectionState.Disconnected
                    }
                }
            }
        binder.linkToDeath(recipient, 0)
        deliveredBinder = binder
        deathRecipient = recipient
        mutableState.value =
            DaemonConnectionState.Connected(
                daemon = daemon,
                pid = daemon.pid,
                uid = daemon.uid,
                versionCode = daemon.versionCode,
                startTimeMs = daemon.startTimeMillis,
            )
    }

    suspend fun probeRunningDaemon() =
        withContext(Dispatchers.IO) {
            if (mutableState.value is DaemonConnectionState.Connected) return@withContext
            mutableState.value = DaemonConnectionState.Connecting
            for (port in XsimContracts.WAKEUP_PORT_START until
                XsimContracts.WAKEUP_PORT_START + XsimContracts.WAKEUP_PORT_COUNT) {
                runCatching {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress("127.0.0.1", port), 300)
                        socket.getOutputStream().write(XsimContracts.WAKEUP_MAGIC.toByteArray(Charsets.UTF_8))
                        socket.getOutputStream().flush()
                    }
                }
                if (mutableState.value is DaemonConnectionState.Connected) return@withContext
            }
            if (mutableState.value is DaemonConnectionState.Connecting) {
                mutableState.value = DaemonConnectionState.Disconnected
            }
        }

    suspend fun awaitConnected(timeoutMs: Long = 10_000L): Boolean =
        withTimeoutOrNull(timeoutMs) {
            while (mutableState.value !is DaemonConnectionState.Connected) delay(50)
            true
        } ?: false
}
