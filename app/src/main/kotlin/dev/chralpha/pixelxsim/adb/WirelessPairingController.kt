package dev.chralpha.pixelxsim.adb

import dev.chralpha.pixelxsim.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

internal class WirelessPairingController(
    private val scope: CoroutineScope,
    private val host: Host,
) {
    internal interface Host {
        fun promote(message: Int)

        fun showPairingPrompt(endpoint: ResolvedEndpoint)

        fun updateStatus(message: Int)

        fun stopForegroundAndPostResult(
            message: Int?,
            detail: String? = null,
        )

        fun cancelResult()

        fun stopSelf()

        fun hasLocalNetworkPermission(): Boolean

        fun observePairing(): Flow<DiscoveryEvent>

        suspend fun discoverConnect(): ResolvedEndpoint?

        suspend fun pair(
            host: String,
            port: Int,
            code: String,
        ): Result<Unit>

        suspend fun startDaemon(endpoint: ResolvedEndpoint): Result<Unit>
    }

    private var discoveryJob: Job? = null
    private var submitJob: Job? = null

    fun start(
        action: String?,
        hostAddress: String = "",
        port: Int = -1,
        rawCode: String = "",
    ) {
        when (action) {
            WirelessPairingService.ACTION_CANCEL -> {
                cancelJobs()
                host.cancelResult()
                host.stopForegroundAndPostResult(null)
                host.stopSelf()
            }
            WirelessPairingService.ACTION_SUBMIT -> {
                host.promote(R.string.pairing_in_progress)
                if (submitJob?.isActive == true) return
                discoveryJob?.cancel()
                val code = WirelessPairingService.sanitizePairingCode(rawCode)
                submitJob =
                    scope.launch {
                        val result = host.pair(hostAddress, port, code)
                        if (result.isSuccess) {
                            host.updateStatus(R.string.pairing_complete)
                            val endpoint = host.discoverConnect()
                            val launch = endpoint?.let { host.startDaemon(it) }
                            if (launch?.isSuccess == true) {
                                finish(R.string.daemon_started)
                            } else {
                                finish(R.string.daemon_start_failed, launch?.exceptionOrNull()?.message)
                            }
                        } else {
                            finish(R.string.pairing_failed, result.exceptionOrNull()?.message)
                        }
                    }
            }
            else -> {
                host.cancelResult()
                discoveryJob?.cancel()
                if (submitJob?.isActive == true) {
                    host.promote(R.string.pairing_in_progress)
                    return
                }
                host.promote(R.string.waiting_for_pairing_code)
                if (!host.hasLocalNetworkPermission()) {
                    finish(R.string.pairing_permission_required)
                    return
                }
                discoveryJob =
                    scope.launch {
                        var lastPromptedEndpoint: ResolvedEndpoint? = null
                        host.observePairing().collect { event ->
                            when (event) {
                                is DiscoveryEvent.Endpoint -> {
                                    val endpoint = event.endpoint
                                    if (endpoint != null && endpoint != lastPromptedEndpoint) {
                                        lastPromptedEndpoint = endpoint
                                        host.showPairingPrompt(endpoint)
                                    } else if (endpoint == null && lastPromptedEndpoint != null) {
                                        lastPromptedEndpoint = null
                                        host.updateStatus(R.string.waiting_for_pairing_code)
                                    }
                                }
                                DiscoveryEvent.PermissionDenied -> finish(R.string.pairing_permission_required)
                                is DiscoveryEvent.Failed -> finish(R.string.pairing_endpoint_not_found)
                            }
                        }
                    }
            }
        }
    }

    fun onTimeout() = finish(R.string.pairing_endpoint_not_found)

    private fun cancelJobs() {
        discoveryJob?.cancel()
        submitJob?.cancel()
    }

    private fun finish(
        message: Int,
        detail: String? = null,
    ) {
        cancelJobs()
        host.stopForegroundAndPostResult(message, detail)
        host.stopSelf()
    }
}
