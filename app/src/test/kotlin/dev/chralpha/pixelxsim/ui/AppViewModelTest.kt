package dev.chralpha.pixelxsim.ui

import android.app.Application
import androidx.lifecycle.ViewModelStore
import dev.chralpha.pixelxsim.adb.DiscoveryEvent
import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.Observation
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.core.model.TimelineEntry
import dev.chralpha.pixelxsim.daemon.IXsimDaemon
import dev.chralpha.pixelxsim.ipc.DaemonConnectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest {
    private val connections = MutableStateFlow<DaemonConnectionState>(DaemonConnectionState.Disconnected)
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val sessions = mutableListOf<Channel<DiscoveryEvent>>()
    private var stopped = 0
    private lateinit var model: AppViewModel
    private var probes = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        model =
            AppViewModel(
                Application(),
                ioDispatcher = dispatcher,
                connections = connections,
                probeRunningDaemon = { probes++ },
                appVersionCode = 1,
                usbCommand = { "adb shell" },
            ) {
                flow {
                    val events = Channel<DiscoveryEvent>(Channel.UNLIMITED)
                    sessions += events
                    try {
                        for (event in events) emit(event)
                    } finally {
                        stopped++
                        events.cancel()
                    }
                }
            }
        store.put("dashboard", model)
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun disconnectedForegroundProbesOnceWithoutFlashingBusy() =
        dashboardTest {
            runCurrent()
            val busyStates = mutableListOf<Boolean>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                model.state.collect { busyStates += it.busy }
            }
            assertTrue(model.state.value.initializing)

            model.setForeground(true)
            model.setForeground(true)
            runCurrent()

            assertTrue(busyStates.none { it })
            assertEquals(1, probes)
            assertFalse(model.state.value.initializing)
        }

    @Test
    fun foregroundReadsFreshAndPeriodicReadsUseTheCache() =
        dashboardTest {
            val daemon = RecoveryDaemon()
            model.setForeground(true)
            runCurrent()
            connections.value = DaemonConnectionState.Connected(daemon, 1, 2000, 1, 0)
            runCurrent()
            assertEquals(1, daemon.fresh)
            assertEquals(1, daemon.cached)

            advanceTimeBy(AppViewModel.CACHED_READ_INTERVAL_MS)
            runCurrent()
            assertEquals(1, daemon.fresh)
            assertEquals(2, daemon.cached)

            model.setForeground(false)
            advanceTimeBy(AppViewModel.CACHED_READ_INTERVAL_MS * 3)
            runCurrent()
            assertEquals(2, daemon.cached)

            model.refresh()
            assertTrue(model.state.value.refreshing)
            runCurrent()
            assertEquals(2, daemon.fresh)
            assertFalse(model.state.value.refreshing)
        }

    @Test
    fun timelineIsFetchedIncrementally() =
        dashboardTest {
            val daemon = RecoveryDaemon()
            daemon.timeline = listOf(TimelineEntry(10, Observation(1)), TimelineEntry(20, Observation(1, 2)))
            connections.value = DaemonConnectionState.Connected(daemon, 1, 2000, 1, 0)
            runCurrent()
            assertEquals(daemon.timeline, model.state.value.timeline)
            daemon.timeline += TimelineEntry(30, Observation(1, 2, callingReady = true))
            model.refresh()
            runCurrent()
            assertEquals(listOf(Long.MIN_VALUE, 20L), daemon.timelineQueries)
            assertEquals(daemon.timeline, model.state.value.timeline)
        }

    @Test
    fun coldLaunchWaitsForPermissionBeforeDiscovering() =
        dashboardTest {
            model.setForeground(true)
            runCurrent()
            assertEquals(0, sessions.size)
            assertNull(model.state.value.endpoint)

            model.updatePermissions(localNetworkGranted = true, notificationGranted = true)
            runCurrent()
            assertEquals(1, sessions.size)
            val endpoint = ResolvedEndpoint("127.0.0.1", 37101)
            sessions.last().send(DiscoveryEvent.Endpoint(endpoint))
            runCurrent()
            assertEquals(endpoint, model.state.value.endpoint)
        }

    @Test
    fun backgroundStopClearsEndpointAndResumeStartsClean() =
        dashboardTest {
            model.updatePermissions(localNetworkGranted = true, notificationGranted = true)
            model.setForeground(true)
            runCurrent()
            sessions.last().send(DiscoveryEvent.Endpoint(ResolvedEndpoint("127.0.0.1", 37101)))
            runCurrent()
            model.setForeground(false)
            runCurrent()
            assertEquals(1, stopped)
            assertNull(model.state.value.endpoint)

            model.setForeground(true)
            runCurrent()
            assertEquals(2, sessions.size)
            assertNull(model.state.value.endpoint)
            val reopened = ResolvedEndpoint("127.0.0.1", 37102)
            sessions.last().send(DiscoveryEvent.Endpoint(reopened))
            runCurrent()
            assertEquals(reopened, model.state.value.endpoint)
        }

    @Test
    fun permissionDenialClearsEndpointAndStopsWithoutRestarting() =
        dashboardTest {
            model.updatePermissions(localNetworkGranted = true, notificationGranted = true)
            model.setForeground(true)
            runCurrent()
            sessions.last().send(DiscoveryEvent.Endpoint(ResolvedEndpoint("127.0.0.1", 37101)))
            runCurrent()
            sessions.last().send(DiscoveryEvent.PermissionDenied)
            runCurrent()
            assertNull(model.state.value.endpoint)
            assertFalse(model.state.value.localNetworkGranted)
            assertEquals(1, stopped)
            model.setForeground(false)
            model.setForeground(true)
            runCurrent()
            assertEquals(1, sessions.size)

            model.setForeground(false)
            model.updatePermissions(localNetworkGranted = true, notificationGranted = true)
            model.setForeground(true)
            runCurrent()
            val reopened = ResolvedEndpoint("127.0.0.1", 37103)
            sessions.last().send(DiscoveryEvent.Endpoint(reopened))
            runCurrent()
            assertEquals(2, sessions.size)
            assertEquals(reopened, model.state.value.endpoint)
        }

    @Test
    fun restoreShowsOperationResultsAndUninstallWaitsForDaemonExit() =
        dashboardTest {
            val daemon = RecoveryDaemon()
            connections.value = DaemonConnectionState.Connected(daemon, 1, 2000, 1, 0)
            runCurrent()
            model.confirmPair(1, 2)
            runCurrent()
            assertEquals(
                2,
                model.state.value.snapshot
                    ?.confirmedCallingSubId,
            )
            model.restoreChanges()
            runCurrent()
            assertEquals(RecoveryResult(null, listOf(daemon.skipped)), model.state.value.recovery)
            assertNull(daemon.reset)
            assertFalse(daemon.stopping)
            model.prepareUninstall()
            runCurrent()
            assertTrue(daemon.stopping)
            assertFalse(model.state.value.uninstallReady)
            connections.value = DaemonConnectionState.Disconnected
            runCurrent()
            assertTrue(model.state.value.uninstallReady)
            assertNull(model.state.value.recovery)
            model.uninstallHandled(null)
            assertFalse(model.state.value.uninstallReady)
        }

    @Test
    fun resetOnlyTargetsTheSelectedSim() =
        dashboardTest {
            val daemon = RecoveryDaemon()
            connections.value = DaemonConnectionState.Connected(daemon, 1, 2000, 1, 0)
            runCurrent()
            model.resetCarrierConfig(2)
            runCurrent()
            assertEquals(2, daemon.reset)
            assertEquals(
                2,
                model.state.value.recovery
                    ?.resetSubId,
            )
            model.dismissRecovery()
            assertNull(model.state.value.recovery)
            assertFalse(daemon.stopping)
        }

    @Test
    fun sameVersionLegacyDaemonOnlyOffersStop() =
        dashboardTest {
            val daemon = RecoveryDaemon()
            daemon.snapshot = daemon.snapshot.copy(supportsObservation = false, watchdogEnabled = true)
            connections.value = DaemonConnectionState.Connected(daemon, 1, 2000, 1, 0)
            runCurrent()
            assertTrue(model.state.value.legacyDaemon)
            assertNull(model.state.value.snapshot)
            assertFalse(model.state.value.usable)
            assertEquals(0, daemon.fresh)
            model.stopDaemon()
            runCurrent()
            assertTrue(daemon.stopping)
        }

    private class RecoveryDaemon : IXsimDaemon.Default() {
        var snapshot = DaemonSnapshot(0, 1, 1, 2000, 0, false, 1, supportsRecovery = true, supportsObservation = true)
        var timeline = emptyList<TimelineEntry>()
        val timelineQueries = mutableListOf<Long>()
        var cached = 0
        var fresh = 0
        val skipped = HealEvent(0, "restore", 1, "Unknown baseline", false)
        var stopping = false
        var reset: Int? = null

        override fun getStatusJson(): String {
            cached++
            return StatusJsonCodec.encodeSnapshot(snapshot)
        }

        override fun refreshStatus(): String {
            fresh++
            return StatusJsonCodec.encodeSnapshot(snapshot)
        }

        override fun getTimelineJson(sinceMs: Long): String {
            timelineQueries += sinceMs
            return StatusJsonCodec.encodeTimeline(timeline.filter { it.atMs > sinceMs })
        }

        override fun getRecentEventsJson() = "[]"

        override fun confirmPair(
            dataSubId: Int,
            callingSubId: Int,
        ) {
            check(dataSubId == snapshot.defaultDataSubId)
            snapshot = snapshot.copy(confirmedCallingSubId = callingSubId)
        }

        override fun restoreChanges() = StatusJsonCodec.encodeEvents(listOf(skipped))

        override fun resetCarrierConfig(subId: Int): String {
            reset = subId
            return "[]"
        }

        override fun shutdown() {
            stopping = true
        }
    }

    private fun dashboardTest(block: suspend TestScope.() -> Unit) =
        runTest(dispatcher) {
            try {
                block()
            } finally {
                store.clear()
                runCurrent()
            }
        }
}
