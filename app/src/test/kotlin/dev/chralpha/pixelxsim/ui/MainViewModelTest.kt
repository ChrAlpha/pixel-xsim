package dev.chralpha.pixelxsim.ui

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import dev.chralpha.pixelxsim.adb.DiscoveryEvent
import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val sessions = mutableListOf<Channel<DiscoveryEvent>>()
    private var stopped = 0
    private lateinit var model: MainViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        model =
            MainViewModel(Application(), ioDispatcher = dispatcher) {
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
    fun disconnectedForegroundDoesNotLaunchRefreshOrFlashBusy() =
        dashboardTest {
            runCurrent()
            val scopeJob = model.viewModelScope.coroutineContext.job
            val initialJobs = scopeJob.children.toSet()
            val busyStates = mutableListOf<Boolean>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                model.state.collect { busyStates += it.busy }
            }

            model.setForeground(true)
            val foregroundJobs = scopeJob.children.toSet()
            runCurrent()

            assertEquals(listOf(false), busyStates)
            assertEquals(initialJobs, foregroundJobs)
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
