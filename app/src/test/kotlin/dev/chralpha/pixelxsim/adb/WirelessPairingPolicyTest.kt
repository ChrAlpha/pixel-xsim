package dev.chralpha.pixelxsim.adb

import android.app.NotificationManager
import dev.chralpha.pixelxsim.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WirelessPairingPolicyTest {
    @Test
    fun channelsConsumedByServiceHaveCorrectImportanceAndSound() {
        assertEquals(listOf("wireless_pairing"), WirelessPairingService.obsoleteChannels)
        val specs = WirelessPairingService.channelSpecs.associateBy { it.id }
        assertEquals(setOf("wireless_pairing_status", "wireless_pairing_alert"), specs.keys)
        val status = specs.getValue("wireless_pairing_status")
        assertEquals(NotificationManager.IMPORTANCE_LOW, status.importance)
        assertEquals(R.string.pairing_channel, status.name)
        assertFalse(status.silent)
        val alert = specs.getValue("wireless_pairing_alert")
        assertEquals(NotificationManager.IMPORTANCE_HIGH, alert.importance)
        assertEquals(R.string.pairing_alert_channel, alert.name)
        assertTrue(alert.silent)
    }

    @Test
    fun resultsSurviveForegroundNotificationRemoval() {
        assertEquals(41, WirelessPairingService.FOREGROUND_NOTIFICATION_ID)
        assertEquals(42, WirelessPairingService.RESULT_NOTIFICATION_ID)
        assertNotEquals(
            WirelessPairingService.FOREGROUND_NOTIFICATION_ID,
            WirelessPairingService.RESULT_NOTIFICATION_ID,
        )
    }

    @Test
    fun stripsWhitespaceWithoutHidingInvalidCodes() {
        for (raw in listOf("123456", " 123 456 ", "\t12\n34\r56 ")) {
            assertEquals("123456", WirelessPairingService.sanitizePairingCode(raw))
            assertTrue(WirelessPairingService.sanitizePairingCode(raw).matches(Regex("\\d{6}")))
        }
        for (raw in listOf("", " \n\t", "12345", "1234567", "123a56", "123-456")) {
            assertFalse(WirelessPairingService.sanitizePairingCode(raw).matches(Regex("\\d{6}")))
        }
        assertEquals("123a56", WirelessPairingService.sanitizePairingCode("123 a56"))
    }

    @Test
    fun missingPermissionPromotesBeforeResultAndStopWithoutDiscovery() =
        runTest {
            val host = RecordingHost().apply { permission = false }
            WirelessPairingController(backgroundScope, host).start(null)
            runCurrent()
            assertEquals(
                listOf(
                    "cancelResult",
                    "promote ${R.string.waiting_for_pairing_code}",
                    "result ${R.string.pairing_permission_required}",
                    "stopSelf",
                ),
                host.calls,
            )
            assertEquals(0, host.observations)
        }

    @Test
    fun endpointUpdatesPromptOnceAndReopenedDialogPromptsAgain() =
        runTest {
            val host = RecordingHost()
            val controller = WirelessPairingController(backgroundScope, host)
            controller.start(null)
            runCurrent()
            host.events.send(DiscoveryEvent.Endpoint(endpoint1))
            runCurrent()
            host.events.send(DiscoveryEvent.Endpoint(endpoint1))
            runCurrent()
            assertEquals(listOf(endpoint1), host.prompts)
            host.events.send(DiscoveryEvent.Endpoint(null))
            runCurrent()
            assertEquals("status ${R.string.waiting_for_pairing_code}", host.calls.last())
            host.events.send(DiscoveryEvent.Endpoint(endpoint2))
            runCurrent()
            assertEquals(listOf(endpoint1, endpoint2), host.prompts)
            assertEquals(1, host.observations)
        }

    @Test
    fun submitSanitizesCodeCancelsDiscoveryAndStartsDaemonBeforeResult() =
        runTest {
            val host = RecordingHost()
            val controller = WirelessPairingController(backgroundScope, host)
            controller.start(null)
            runCurrent()
            host.calls.clear()
            controller.start(WirelessPairingService.ACTION_SUBMIT, endpoint1.host, endpoint1.port, " 123 456 ")
            runCurrent()
            assertEquals(
                listOf(
                    "promote ${R.string.pairing_in_progress}",
                    "discoveryStopped",
                    "pair 127.0.0.1 37001 123456",
                    "status ${R.string.pairing_complete}",
                    "discoverConnect",
                    "startDaemon $connectEndpoint",
                    "result ${R.string.daemon_started}",
                    "stopSelf",
                ),
                host.calls,
            )
            assertEquals(1, host.pairs)
            assertEquals(1, host.stoppedDiscovery)
        }

    @Test
    fun duplicateSubmitAndDefaultStartPreserveActivePairing() =
        runTest {
            val host = RecordingHost().apply { pairGate = CompletableDeferred() }
            val controller = WirelessPairingController(backgroundScope, host)
            controller.start(WirelessPairingService.ACTION_SUBMIT, endpoint1.host, endpoint1.port, "123456")
            runCurrent()
            controller.start(WirelessPairingService.ACTION_SUBMIT, endpoint2.host, endpoint2.port, "654321")
            controller.start(null)
            runCurrent()
            assertEquals(1, host.pairs)
            assertEquals(0, host.observations)
            assertEquals(
                listOf(
                    "promote ${R.string.pairing_in_progress}",
                    "pair 127.0.0.1 37001 123456",
                    "promote ${R.string.pairing_in_progress}",
                    "cancelResult",
                    "promote ${R.string.pairing_in_progress}",
                ),
                host.calls,
            )
            host.pairGate!!.complete(Unit)
            runCurrent()
            assertEquals("result ${R.string.daemon_started}", host.calls[host.calls.lastIndex - 1])
        }

    @Test
    fun cancelStopsDiscoveryAndSubmissionAndRemovesNotifications() =
        runTest {
            for (submitting in listOf(false, true)) {
                val host = RecordingHost().apply { pairGate = CompletableDeferred() }
                val controller = WirelessPairingController(backgroundScope, host)
                controller.start(null)
                runCurrent()
                if (submitting) {
                    controller.start(WirelessPairingService.ACTION_SUBMIT, endpoint1.host, endpoint1.port, "123456")
                    runCurrent()
                }
                host.calls.clear()
                controller.start(WirelessPairingService.ACTION_CANCEL)
                runCurrent()
                assertEquals(listOf("cancelResult", "removeForeground", "stopSelf"), host.calls.take(3))
                assertEquals(1, host.stoppedDiscovery)
                if (submitting) assertEquals(1, host.cancelledPairs)
                host.pairGate!!.complete(Unit)
                runCurrent()
                assertFalse(host.calls.contains("discoverConnect"))
            }
        }

    @Test
    fun permissionRevocationEndsDiscoveryAndPostsPermissionResult() =
        runTest {
            val host = RecordingHost()
            WirelessPairingController(backgroundScope, host).start(null)
            runCurrent()
            host.events.send(DiscoveryEvent.Endpoint(endpoint1))
            runCurrent()
            host.events.send(DiscoveryEvent.PermissionDenied)
            runCurrent()
            assertTrue(
                host.calls.indexOf("result ${R.string.pairing_permission_required}") < host.calls.indexOf("stopSelf"),
            )
            assertEquals(1, host.stoppedDiscovery)
            assertEquals(1, host.observations)
            host.events.send(DiscoveryEvent.Endpoint(endpoint2))
            runCurrent()
            assertEquals(listOf(endpoint1), host.prompts)
        }

    @Test
    fun timeoutCancelsDiscoveryOrSubmitBeforePostingResultAndStopping() =
        runTest {
            for (submitting in listOf(false, true)) {
                val host = RecordingHost().apply { pairGate = CompletableDeferred() }
                val controller = WirelessPairingController(backgroundScope, host)
                controller.start(null)
                runCurrent()
                if (submitting) {
                    controller.start(WirelessPairingService.ACTION_SUBMIT, endpoint1.host, endpoint1.port, "123456")
                    runCurrent()
                }
                host.calls.clear()
                controller.onTimeout()
                runCurrent()
                assertEquals(listOf("result ${R.string.pairing_endpoint_not_found}", "stopSelf"), host.calls.take(2))
                assertEquals(1, host.stoppedDiscovery)
                if (submitting) assertEquals(1, host.cancelledPairs)
                host.pairGate!!.complete(Unit)
                runCurrent()
                assertFalse(host.calls.contains("discoverConnect"))
            }
        }

    private val endpoint1 = ResolvedEndpoint("127.0.0.1", 37001)
    private val endpoint2 = ResolvedEndpoint("127.0.0.1", 37002)
    private val connectEndpoint = ResolvedEndpoint("127.0.0.1", 38001)

    private inner class RecordingHost : WirelessPairingController.Host {
        val calls = mutableListOf<String>()
        val prompts = mutableListOf<ResolvedEndpoint>()
        val events = Channel<DiscoveryEvent>(Channel.UNLIMITED)
        var permission = true
        var observations = 0
        var stoppedDiscovery = 0
        var pairs = 0
        var cancelledPairs = 0
        var pairGate: CompletableDeferred<Unit>? = null

        override fun promote(message: Int) {
            calls += "promote $message"
        }

        override fun showPairingPrompt(endpoint: ResolvedEndpoint) {
            calls += "prompt $endpoint"
            prompts += endpoint
        }

        override fun updateStatus(message: Int) {
            calls += "status $message"
        }

        override fun stopForegroundAndPostResult(
            message: Int?,
            detail: String?,
        ) {
            calls += if (message == null) "removeForeground" else "result $message"
        }

        override fun cancelResult() {
            calls += "cancelResult"
        }

        override fun stopSelf() {
            calls += "stopSelf"
        }

        override fun hasLocalNetworkPermission() = permission

        override fun observePairing(): Flow<DiscoveryEvent> =
            flow {
                observations++
                try {
                    for (event in events) emit(event)
                } finally {
                    stoppedDiscovery++
                    calls += "discoveryStopped"
                }
            }

        override suspend fun discoverConnect(): ResolvedEndpoint {
            calls += "discoverConnect"
            return connectEndpoint
        }

        override suspend fun pair(
            host: String,
            port: Int,
            code: String,
        ): Result<Unit> {
            calls += "pair $host $port $code"
            pairs++
            var completed = false
            try {
                pairGate?.await()
                completed = true
                return Result.success(Unit)
            } finally {
                if (!completed) cancelledPairs++
            }
        }

        override suspend fun startDaemon(endpoint: ResolvedEndpoint): Result<Unit> {
            calls += "startDaemon $endpoint"
            return Result.success(Unit)
        }
    }
}
