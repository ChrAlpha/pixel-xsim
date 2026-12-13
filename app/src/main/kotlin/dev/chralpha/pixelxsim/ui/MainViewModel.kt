package dev.chralpha.pixelxsim.ui

import android.app.Application
import android.os.DeadObjectException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.adb.AdbMdnsDiscovery
import dev.chralpha.pixelxsim.adb.DiscoveryEvent
import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.adb.WirelessAdbActivator
import dev.chralpha.pixelxsim.adb.WirelessCommandBuilder
import dev.chralpha.pixelxsim.adb.WirelessPairingService
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.daemon.IXsimDaemon
import dev.chralpha.pixelxsim.ipc.DaemonConnectionHolder
import dev.chralpha.pixelxsim.ipc.DaemonConnectionState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class RecoveryResult(
    val resetSubId: Int?,
    val events: List<HealEvent>,
)

data class DashboardState(
    val legacyDaemon: Boolean = false,
    val recovery: RecoveryResult? = null,
    val uninstallReady: Boolean = false,
    val connection: DaemonConnectionState = DaemonConnectionState.Disconnected,
    val snapshot: DaemonSnapshot? = null,
    val endpoint: ResolvedEndpoint? = null,
    val events: List<String> = emptyList(),
    val error: String? = null,
    val busy: Boolean = false,
    val localNetworkGranted: Boolean = false,
    val notificationGranted: Boolean = false,
) {
    val allPermissionsGranted: Boolean get() = localNetworkGranted && notificationGranted
}

class MainViewModel internal constructor(
    application: Application,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val connections: StateFlow<DaemonConnectionState> = DaemonConnectionHolder.state,
    private val observeConnect: (() -> Flow<DiscoveryEvent>)?,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, observeConnect = null)

    private val discoveryDelegate = lazy { AdbMdnsDiscovery(application) }
    private val discovery by discoveryDelegate
    private val activator by lazy { WirelessAdbActivator(application) }
    private val mutableState = MutableStateFlow(DashboardState())
    val state: StateFlow<DashboardState> = mutableState.asStateFlow()
    private var foreground = false
    private var connectDiscoveryJob: Job? = null

    init {
        viewModelScope.launch {
            connections.collect { connection ->
                mutableState.value =
                    if (connection is DaemonConnectionState.Disconnected) {
                        mutableState.value.copy(connection = connection, snapshot = null, events = emptyList())
                    } else {
                        mutableState.value.copy(
                            connection = connection,
                            snapshot = null,
                            legacyDaemon = false,
                            recovery = null,
                            uninstallReady = false,
                        )
                    }
                syncConnectDiscovery()
                if (connection is DaemonConnectionState.Connected) refresh()
            }
        }
        viewModelScope.launch {
            while (true) {
                if (foreground && mutableState.value.connection is DaemonConnectionState.Connected) refreshStatus()
                delay(4_000)
            }
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        syncConnectDiscovery()
        if (value) refresh()
    }

    fun refresh() = refreshStatus(clearError = true)

    private fun refreshStatus(clearError: Boolean = false) {
        if (connectedDaemon() == null || (state.value.busy && state.value.snapshot != null)) return
        viewModelScope.launch {
            runAction(clearError = clearError) {
                val daemon = connectedDaemon() ?: return@runAction
                val snapshot = StatusJsonCodec.decodeSnapshot(daemon.getStatusJson())
                if (!snapshot.supportsRecovery) {
                    withContext(Dispatchers.Main.immediate) {
                        if (connectedDaemon() === daemon) {
                            mutableState.value = mutableState.value.copy(legacyDaemon = true, snapshot = null)
                        }
                    }
                    return@runAction
                }
                val events =
                    StatusJsonCodec.decodeEvents(daemon.getRecentEventsJson()).takeLast(60).map {
                        val target = it.subId?.let { id -> " sub=$id" }.orEmpty()
                        val detail = if (it.ok) it.detail else it.error ?: "Failed: ${it.detail}"
                        "${it.timestampMs} ${it.op}$target: $detail"
                    }
                withContext(Dispatchers.Main.immediate) {
                    if (connectedDaemon() === daemon) {
                        mutableState.value = mutableState.value.copy(snapshot = snapshot, events = events)
                    }
                }
            }
        }
    }

    fun confirmPair(
        dataSubId: Int,
        callingSubId: Int,
    ) = daemonAction { it.confirmPair(dataSubId, callingSubId) }

    fun restoreChanges() = recover(null)

    fun resetCarrierConfig(subId: Int) = recover(subId)

    private fun recover(resetSubId: Int?) =
        daemonAction { daemon ->
            val json = if (resetSubId == null) daemon.restoreChanges() else daemon.resetCarrierConfig(resetSubId)
            val result = RecoveryResult(resetSubId, StatusJsonCodec.decodeEvents(json))
            withContext(Dispatchers.Main.immediate) {
                if (connectedDaemon() === daemon) {
                    mutableState.value = mutableState.value.copy(recovery = result)
                }
            }
        }

    fun dismissRecovery() {
        mutableState.value = mutableState.value.copy(recovery = null)
    }

    fun prepareUninstall() {
        val daemon = connectedDaemon() ?: return
        viewModelScope.launch {
            runAction {
                try {
                    daemon.shutdown()
                } catch (_: DeadObjectException) {
                    // The daemon can exit before the synchronous Binder reply.
                }
                val stopped =
                    withTimeoutOrNull(5_000) {
                        connections.first { it is DaemonConnectionState.Disconnected }
                    }
                check(stopped != null) { getApplication<Application>().getString(R.string.shutdown_timeout) }
                withContext(Dispatchers.Main.immediate) {
                    mutableState.value = mutableState.value.copy(recovery = null, uninstallReady = true)
                }
            }
        }
    }

    fun uninstallHandled(error: String?) {
        mutableState.value = mutableState.value.copy(uninstallReady = false, error = error)
    }

    fun fixAll() = daemonAction { it.runFixAll() }

    fun kickIwlan() = daemonAction { it.runKickIwlan() }

    fun toggleWatchdog(enabled: Boolean) =
        daemonAction {
            it.setWatchdogEnabled(enabled)
        }

    fun toggleGoogleVpnExclusion(excluded: Boolean) =
        daemonAction {
            it.setIwlanVpnExcluded(excluded)
        }

    fun toggleSubSwitches(
        subId: Int,
        autoData: Boolean,
        crossSim: Boolean,
    ) = daemonAction {
        it.setSubSwitches(subId, autoData, crossSim)
    }

    fun stopDaemon() {
        viewModelScope.launch { runAction { connectedDaemon()?.shutdown() } }
    }

    fun startWireless(
        host: String = state.value.endpoint?.host ?: "",
        port: Int = state.value.endpoint?.port ?: -1,
    ) {
        viewModelScope.launch {
            runAction {
                require(host.isNotBlank() && port in 1..65535) { "Invalid wireless debugging endpoint" }
                activator.startDaemon(host, port).getOrThrow()
            }
        }
    }

    fun pairManually(
        host: String,
        port: Int,
        code: String,
        connectionEndpoint: ResolvedEndpoint?,
    ) {
        viewModelScope.launch {
            runAction {
                activator.pair(host, port, code).getOrThrow()
                val endpoint =
                    connectionEndpoint ?: discovery.discover(AdbMdnsDiscovery.CONNECT_SERVICE, 15_000)
                        ?: error("Wireless ADB connection endpoint was not found")
                activator.startDaemon(endpoint.host, endpoint.port).getOrThrow()
            }
        }
    }

    fun startPairingService() {
        val intent = android.content.Intent(getApplication(), WirelessPairingService::class.java)
        androidx.core.content.ContextCompat
            .startForegroundService(getApplication(), intent)
    }

    fun usbCommand(): String =
        WirelessCommandBuilder.buildUsbAdbCommand(
            getApplication<Application>().packageName,
            android.os.Process.myUid() / 100_000,
            getApplication<Application>()
                .packageManager
                .getPackageInfo(getApplication<Application>().packageName, 0)
                .longVersionCode
                .toInt(),
        )

    fun reconnect() {
        viewModelScope.launch {
            runAction {
                DaemonConnectionHolder.probeRunningDaemon()
                check(DaemonConnectionHolder.awaitConnected()) { "Daemon did not connect" }
            }
        }
    }

    fun updatePermissions(
        localNetworkGranted: Boolean,
        notificationGranted: Boolean,
    ) {
        mutableState.value =
            mutableState.value.copy(
                localNetworkGranted = localNetworkGranted,
                notificationGranted = notificationGranted,
            )
        syncConnectDiscovery()
    }

    private fun syncConnectDiscovery() {
        val state = mutableState.value
        if (!foreground || !state.localNetworkGranted || state.connection !is DaemonConnectionState.Disconnected) {
            connectDiscoveryJob?.cancel()
            connectDiscoveryJob = null
            mutableState.value = state.copy(endpoint = null)
            return
        }
        if (connectDiscoveryJob?.isActive == true) return
        connectDiscoveryJob =
            viewModelScope.launch {
                (observeConnect?.invoke() ?: discovery.observe(AdbMdnsDiscovery.CONNECT_SERVICE)).collect { event ->
                    when (event) {
                        is DiscoveryEvent.Endpoint ->
                            mutableState.value =
                                mutableState.value.copy(endpoint = event.endpoint)
                        DiscoveryEvent.PermissionDenied -> {
                            mutableState.value = mutableState.value.copy(endpoint = null, localNetworkGranted = false)
                            connectDiscoveryJob?.cancel()
                        }
                        is DiscoveryEvent.Failed -> mutableState.value = mutableState.value.copy(endpoint = null)
                    }
                }
            }
    }

    private fun daemonAction(action: suspend (IXsimDaemon) -> Unit) {
        viewModelScope.launch {
            val daemon = connectedDaemon() ?: return@launch
            runAction { action(daemon) }
            refreshStatus()
        }
    }

    private fun connectedDaemon(): IXsimDaemon? =
        (mutableState.value.connection as? DaemonConnectionState.Connected)?.daemon

    private suspend fun runAction(
        clearError: Boolean = true,
        block: suspend () -> Unit,
    ) {
        mutableState.value = mutableState.value.copy(busy = true, error = if (clearError) null else state.value.error)
        try {
            withContext(ioDispatcher) { block() }
        } catch (failure: Exception) {
            mutableState.value = mutableState.value.copy(error = failure.message ?: failure.javaClass.simpleName)
        } finally {
            mutableState.value = mutableState.value.copy(busy = false)
        }
    }

    override fun onCleared() {
        connectDiscoveryJob?.cancel()
        if (discoveryDelegate.isInitialized()) discovery.close()
    }
}
