package dev.chralpha.pixelxsim.ui

import android.app.Application
import android.os.DeadObjectException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.chralpha.pixelxsim.BuildConfig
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
import dev.chralpha.pixelxsim.core.model.TIMELINE_CAPACITY
import dev.chralpha.pixelxsim.core.model.TimelineEntry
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class RecoveryResult(
    val resetSubId: Int?,
    val events: List<HealEvent>,
)

/** The user action currently running; drives control-level progress and disables conflicting controls. */
sealed interface PendingAction {
    data object AutoRepair : PendingAction

    data object FixNow : PendingAction

    data object KickIwlan : PendingAction

    data object VpnExclusion : PendingAction

    data class SimSwitches(
        val subId: Int,
    ) : PendingAction

    data object ConfirmPair : PendingAction

    data object Restore : PendingAction

    data class ResetCarrier(
        val subId: Int,
    ) : PendingAction

    data object Uninstall : PendingAction

    data object Stop : PendingAction

    data object Reconnect : PendingAction

    data object StartDaemon : PendingAction

    data object Pair : PendingAction
}

data class AppUiState(
    val connection: DaemonConnectionState = DaemonConnectionState.Disconnected,
    /** True until the first foreground probe for an already running daemon has finished. */
    val initializing: Boolean = true,
    val legacyDaemon: Boolean = false,
    val snapshot: DaemonSnapshot? = null,
    /** Daemon events, oldest first. */
    val events: List<HealEvent> = emptyList(),
    /** Observation changes since the daemon started, oldest first. */
    val timeline: List<TimelineEntry> = emptyList(),
    val endpoint: ResolvedEndpoint? = null,
    val recovery: RecoveryResult? = null,
    val uninstallReady: Boolean = false,
    val error: String? = null,
    val pending: PendingAction? = null,
    /** A user-requested fresh observation (pull to refresh) is running. */
    val refreshing: Boolean = false,
    val localNetworkGranted: Boolean = false,
    val notificationGranted: Boolean = false,
    val usbCommand: String = "",
    val appVersionCode: Int = 0,
) {
    val allPermissionsGranted: Boolean get() = localNetworkGranted && notificationGranted
    val busy: Boolean get() = pending != null
    val connected: DaemonConnectionState.Connected? get() = connection as? DaemonConnectionState.Connected
    val versionMismatch: Boolean get() = connected?.let { it.versionCode != appVersionCode } ?: false

    /** The daemon is connected, current, and understood by this app. */
    val usable: Boolean get() = connected != null && !versionMismatch && !legacyDaemon

    /** Usable and idle: user actions may start. */
    val available: Boolean get() = usable && !busy

    val pairConfirmed: Boolean get() = snapshot?.confirmedCallingSubId != null

    /** Repairs need a confirmed SIM pair. */
    val canRepair: Boolean get() = available && pairConfirmed
}

/** Everything screens can ask the daemon or app to do. Implemented by [AppViewModel]; faked in previews/tests. */
interface AppActions {
    /** Observe now, including the slower detail probe. */
    fun refresh()

    fun setAutoRepair(enabled: Boolean)

    fun fixNow()

    fun kickIwlan()

    fun setGoogleVpnExclusion(excluded: Boolean)

    fun setSimSwitches(
        subId: Int,
        autoData: Boolean,
        crossSim: Boolean,
    )

    fun confirmPair(
        dataSubId: Int,
        callingSubId: Int,
    )

    fun restoreChanges()

    fun resetCarrierConfig(subId: Int)

    fun dismissRecovery()

    fun prepareUninstall()

    fun stopDaemon()

    fun reconnect()

    fun startWireless(endpoint: ResolvedEndpoint)

    fun pairManually(
        host: String,
        port: Int,
        code: String,
        connectionEndpoint: ResolvedEndpoint?,
    )

    fun startPairingService()

    fun dismissError()
}

class AppViewModel internal constructor(
    application: Application,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val connections: StateFlow<DaemonConnectionState> = DaemonConnectionHolder.state,
    private val probeRunningDaemon: suspend () -> Unit = {
        DaemonConnectionHolder.probeRunningDaemon()
        DaemonConnectionHolder.awaitConnected(PROBE_SETTLE_MS)
    },
    appVersionCode: Int = BuildConfig.VERSION_CODE,
    usbCommand: () -> String = { defaultUsbCommand(application) },
    private val observeConnect: (() -> Flow<DiscoveryEvent>)? = null,
) : AndroidViewModel(application),
    AppActions {
    constructor(application: Application) : this(application, observeConnect = null)

    private val discoveryDelegate = lazy { AdbMdnsDiscovery(application) }
    private val discovery by discoveryDelegate
    private val activator by lazy { WirelessAdbActivator(application) }
    private val mutableState =
        MutableStateFlow(AppUiState(usbCommand = usbCommand(), appVersionCode = appVersionCode))
    val state: StateFlow<AppUiState> = mutableState.asStateFlow()
    private var foreground = false
    private var connectDiscoveryJob: Job? = null
    private var probeJob: Job? = null
    private var readJob: Job? = null

    /** Each read takes a generation; only the newest read may publish, so a slow stale read never wins. */
    private var readGeneration = 0

    init {
        viewModelScope.launch {
            connections.collect { connection ->
                mutableState.update {
                    it.copy(
                        connection = connection,
                        snapshot = null,
                        events = emptyList(),
                        timeline = emptyList(),
                        legacyDaemon = false,
                        recovery = if (connection is DaemonConnectionState.Disconnected) it.recovery else null,
                        uninstallReady = false,
                    )
                }
                syncConnectDiscovery()
                if (connection is DaemonConnectionState.Connected) read(fresh = foreground)
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(CACHED_READ_INTERVAL_MS)
                if (foreground && readJob?.isActive != true) read(fresh = false)
            }
        }
    }

    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        syncConnectDiscovery()
        if (!value) return
        if (mutableState.value.connection is DaemonConnectionState.Disconnected) {
            probe()
        } else {
            mutableState.update { it.copy(initializing = false) }
            read(fresh = true)
        }
    }

    override fun refresh() {
        if (mutableState.value.connected == null) return
        mutableState.update { it.copy(refreshing = true, error = null) }
        read(fresh = true)
    }

    override fun dismissError() = mutableState.update { it.copy(error = null) }

    /** Reads the daemon's state. [fresh] asks it to observe now; otherwise it returns its latest observation. */
    private fun read(fresh: Boolean) {
        val daemon = connectedDaemon() ?: return
        val generation = ++readGeneration
        readJob =
            viewModelScope.launch {
                val result =
                    runCatching {
                        withContext(ioDispatcher) {
                            val cached = StatusJsonCodec.decodeSnapshot(daemon.getStatusJson())
                            if (!(cached.supportsRecovery && cached.supportsObservation)) return@withContext null
                            val snapshot = if (fresh) StatusJsonCodec.decodeSnapshot(daemon.refreshStatus()) else cached
                            val since =
                                mutableState.value.timeline
                                    .lastOrNull()
                                    ?.atMs ?: Long.MIN_VALUE
                            val newEntries = StatusJsonCodec.decodeTimeline(daemon.getTimelineJson(since))
                            val events = StatusJsonCodec.decodeEvents(daemon.getRecentEventsJson())
                            Triple(snapshot, newEntries, events)
                        }
                    }
                if (generation != readGeneration || connectedDaemon() !== daemon) return@launch
                result.fold(
                    onSuccess = { read ->
                        mutableState.update { current ->
                            if (read == null) {
                                current.copy(legacyDaemon = true, snapshot = null, refreshing = false)
                            } else {
                                val (snapshot, newEntries, events) = read
                                current.copy(
                                    snapshot = snapshot,
                                    timeline = (current.timeline + newEntries).takeLast(TIMELINE_CAPACITY),
                                    events = events,
                                    refreshing = false,
                                    initializing = false,
                                )
                            }
                        }
                    },
                    // Periodic cached reads fail silently (the data age shows staleness); fresh reads report.
                    onFailure = { failure ->
                        mutableState.update {
                            it.copy(
                                refreshing = false,
                                error = if (fresh) failure.message ?: failure.javaClass.simpleName else it.error,
                            )
                        }
                    },
                )
            }
    }

    private fun probe() {
        if (probeJob?.isActive == true) return
        probeJob =
            viewModelScope.launch {
                runCatching { withContext(ioDispatcher) { probeRunningDaemon() } }
                mutableState.update { it.copy(initializing = false) }
            }
    }

    override fun confirmPair(
        dataSubId: Int,
        callingSubId: Int,
    ) = daemonAction(PendingAction.ConfirmPair) { it.confirmPair(dataSubId, callingSubId) }

    override fun restoreChanges() = recover(null)

    override fun resetCarrierConfig(subId: Int) = recover(subId)

    private fun recover(resetSubId: Int?) =
        daemonAction(
            if (resetSubId ==
                null
            ) {
                PendingAction.Restore
            } else {
                PendingAction.ResetCarrier(resetSubId)
            },
        ) { daemon ->
            val json = if (resetSubId == null) daemon.restoreChanges() else daemon.resetCarrierConfig(resetSubId)
            val result = RecoveryResult(resetSubId, StatusJsonCodec.decodeEvents(json))
            withContext(Dispatchers.Main.immediate) {
                if (connectedDaemon() === daemon) mutableState.update { it.copy(recovery = result) }
            }
        }

    override fun dismissRecovery() = mutableState.update { it.copy(recovery = null) }

    override fun prepareUninstall() {
        val daemon = connectedDaemon() ?: return
        viewModelScope.launch {
            runAction(PendingAction.Uninstall) {
                try {
                    daemon.shutdown()
                } catch (_: DeadObjectException) {
                    // The daemon can exit before the synchronous Binder reply.
                }
                val stopped =
                    withTimeoutOrNull(SHUTDOWN_TIMEOUT_MS) {
                        connections.first { it is DaemonConnectionState.Disconnected }
                    }
                check(stopped != null) { getApplication<Application>().getString(R.string.shutdown_timeout) }
                withContext(Dispatchers.Main.immediate) {
                    mutableState.update { it.copy(recovery = null, uninstallReady = true) }
                }
            }
        }
    }

    fun uninstallHandled(error: String?) = mutableState.update { it.copy(uninstallReady = false, error = error) }

    override fun fixNow() = daemonAction(PendingAction.FixNow) { it.runFixAll() }

    override fun kickIwlan() = daemonAction(PendingAction.KickIwlan) { it.runKickIwlan() }

    override fun setAutoRepair(enabled: Boolean) =
        daemonAction(PendingAction.AutoRepair) { it.setWatchdogEnabled(enabled) }

    override fun setGoogleVpnExclusion(excluded: Boolean) =
        daemonAction(PendingAction.VpnExclusion) { it.setIwlanVpnExcluded(excluded) }

    override fun setSimSwitches(
        subId: Int,
        autoData: Boolean,
        crossSim: Boolean,
    ) = daemonAction(PendingAction.SimSwitches(subId)) { it.setSubSwitches(subId, autoData, crossSim) }

    override fun stopDaemon() {
        viewModelScope.launch { runAction(PendingAction.Stop) { connectedDaemon()?.shutdown() } }
    }

    override fun startWireless(endpoint: ResolvedEndpoint) {
        viewModelScope.launch {
            runAction(PendingAction.StartDaemon) {
                require(
                    endpoint.host.isNotBlank() && endpoint.port in 1..65535,
                ) { "Invalid wireless debugging endpoint" }
                activator.startDaemon(endpoint.host, endpoint.port).getOrThrow()
            }
        }
    }

    override fun pairManually(
        host: String,
        port: Int,
        code: String,
        connectionEndpoint: ResolvedEndpoint?,
    ) {
        viewModelScope.launch {
            runAction(PendingAction.Pair) {
                activator.pair(host, port, code).getOrThrow()
                val endpoint =
                    connectionEndpoint ?: discovery.discover(AdbMdnsDiscovery.CONNECT_SERVICE, 15_000)
                        ?: error("Wireless ADB connection endpoint was not found")
                activator.startDaemon(endpoint.host, endpoint.port).getOrThrow()
            }
        }
    }

    override fun startPairingService() {
        val intent = android.content.Intent(getApplication(), WirelessPairingService::class.java)
        androidx.core.content.ContextCompat
            .startForegroundService(getApplication(), intent)
    }

    override fun reconnect() {
        viewModelScope.launch {
            runAction(PendingAction.Reconnect) {
                DaemonConnectionHolder.probeRunningDaemon()
                check(DaemonConnectionHolder.awaitConnected()) { "Daemon did not connect" }
            }
        }
    }

    fun updatePermissions(
        localNetworkGranted: Boolean,
        notificationGranted: Boolean,
    ) {
        mutableState.update {
            it.copy(localNetworkGranted = localNetworkGranted, notificationGranted = notificationGranted)
        }
        syncConnectDiscovery()
    }

    private fun syncConnectDiscovery() {
        val state = mutableState.value
        if (!foreground || !state.localNetworkGranted || state.connection !is DaemonConnectionState.Disconnected) {
            connectDiscoveryJob?.cancel()
            connectDiscoveryJob = null
            mutableState.update { it.copy(endpoint = null) }
            return
        }
        if (connectDiscoveryJob?.isActive == true) return
        connectDiscoveryJob =
            viewModelScope.launch {
                (observeConnect?.invoke() ?: discovery.observe(AdbMdnsDiscovery.CONNECT_SERVICE)).collect { event ->
                    when (event) {
                        is DiscoveryEvent.Endpoint -> mutableState.update { it.copy(endpoint = event.endpoint) }
                        DiscoveryEvent.PermissionDenied -> {
                            mutableState.update { it.copy(endpoint = null, localNetworkGranted = false) }
                            connectDiscoveryJob?.cancel()
                        }
                        is DiscoveryEvent.Failed -> mutableState.update { it.copy(endpoint = null) }
                    }
                }
            }
    }

    private fun daemonAction(
        pending: PendingAction,
        action: suspend (IXsimDaemon) -> Unit,
    ) {
        viewModelScope.launch {
            val daemon = connectedDaemon() ?: return@launch
            runAction(pending) { action(daemon) }
            read(fresh = false)
        }
    }

    private fun connectedDaemon(): IXsimDaemon? = mutableState.value.connected?.daemon

    private suspend fun runAction(
        pending: PendingAction,
        block: suspend () -> Unit,
    ) {
        mutableState.update { it.copy(pending = pending, error = null) }
        try {
            withContext(ioDispatcher) { block() }
        } catch (failure: Exception) {
            mutableState.update { it.copy(error = failure.message ?: failure.javaClass.simpleName) }
        } finally {
            mutableState.update { it.copy(pending = null) }
        }
    }

    override fun onCleared() {
        connectDiscoveryJob?.cancel()
        if (discoveryDelegate.isInitialized()) discovery.close()
    }

    companion object {
        const val CACHED_READ_INTERVAL_MS = 30_000L
        private const val PROBE_SETTLE_MS = 2_000L
        private const val SHUTDOWN_TIMEOUT_MS = 5_000L

        private fun defaultUsbCommand(application: Application): String =
            WirelessCommandBuilder.buildUsbAdbCommand(
                application.packageName,
                android.os.Process.myUid() / 100_000,
                application.packageManager
                    .getPackageInfo(application.packageName, 0)
                    .longVersionCode
                    .toInt(),
            )
    }
}
