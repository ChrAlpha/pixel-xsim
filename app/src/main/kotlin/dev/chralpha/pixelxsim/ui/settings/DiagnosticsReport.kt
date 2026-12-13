package dev.chralpha.pixelxsim.ui.settings

import android.os.Build
import dev.chralpha.pixelxsim.BuildConfig
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.ui.AppUiState
import java.time.Instant

/** The app build and device a diagnostics report describes. */
internal data class DeviceInfo(
    val appVersionName: String,
    val appVersionCode: Int,
    val androidRelease: String,
    val sdkInt: Int,
    val manufacturer: String,
    val model: String,
    val fingerprint: String,
) {
    companion object {
        fun current() =
            DeviceInfo(
                appVersionName = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
                androidRelease = Build.VERSION.RELEASE,
                sdkInt = Build.VERSION.SDK_INT,
                manufacturer = Build.MANUFACTURER,
                model = Build.MODEL,
                fingerprint = Build.FINGERPRINT,
            )
    }
}

/**
 * Plain-text diagnostics for bug reports: versions and device first, then the daemon's snapshot, timeline and
 * events as [StatusJsonCodec] JSON (one line each) so they can be decoded again. Technical English by design.
 */
internal fun diagnosticsReport(
    device: DeviceInfo,
    state: AppUiState,
    generatedAtMs: Long,
): String =
    buildString {
        val connected = state.connected
        val daemon =
            if (connected == null) {
                "not connected"
            } else {
                buildString {
                    append("version ${connected.versionCode}, PID ${connected.pid}, UID ${connected.uid}")
                    if (state.legacyDaemon) append(", legacy")
                    if (state.versionMismatch) append(", does not match app")
                }
            }
        appendLine("Pixel XSIM diagnostics")
        appendLine("Generated: ${Instant.ofEpochMilli(generatedAtMs)}")
        appendLine("App: ${device.appVersionName} (${device.appVersionCode})")
        appendLine("Daemon: $daemon")
        appendLine("Android: ${device.androidRelease} (SDK ${device.sdkInt})")
        appendLine("Device: ${device.manufacturer} ${device.model}")
        appendLine("Fingerprint: ${device.fingerprint}")
        appendLine()
        appendLine("Snapshot:")
        appendLine(state.snapshot?.let(StatusJsonCodec::encodeSnapshot) ?: "unavailable")
        appendLine()
        appendLine("Timeline (${state.timeline.size}):")
        appendLine(StatusJsonCodec.encodeTimeline(state.timeline))
        appendLine()
        appendLine("Events (${state.events.size}):")
        append(StatusJsonCodec.encodeEvents(state.events))
    }
