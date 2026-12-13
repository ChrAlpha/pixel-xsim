package dev.chralpha.pixelxsim.ui.settings

import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticsReportTest {
    private val device =
        DeviceInfo(
            appVersionName = "1.2.3",
            appVersionCode = 10203,
            androidRelease = "16",
            sdkInt = 36,
            manufacturer = "Google",
            model = "Pixel 9",
            fingerprint = "google/tokay/tokay:16/BP2A.250605.031/13578112:user/release-keys",
        )

    private fun String.after(header: String): String = lines().let { it[it.indexOf(header) + 1] }

    @Test
    fun `report starts with versions and device, then decodable daemon state`() {
        val report = diagnosticsReport(device, Fixtures.healthy, Fixtures.NOW)

        assertEquals(
            listOf(
                "Pixel XSIM diagnostics",
                "Generated: 2025-12-13T04:26:40Z",
                "App: 1.2.3 (10203)",
                "Daemon: version 2, PID 4242, UID 2000",
                "Android: 16 (SDK 36)",
                "Device: Google Pixel 9",
                "Fingerprint: google/tokay/tokay:16/BP2A.250605.031/13578112:user/release-keys",
                "",
                "Snapshot:",
            ),
            report.lines().take(9),
        )
        assertEquals(Fixtures.healthy.snapshot, StatusJsonCodec.decodeSnapshot(report.after("Snapshot:")))
        assertEquals(Fixtures.timeline, StatusJsonCodec.decodeTimeline(report.after("Timeline (9):")))
        assertEquals(Fixtures.events, StatusJsonCodec.decodeEvents(report.after("Events (7):")))
    }

    @Test
    fun `report without a daemon still describes the app and device`() {
        val report = diagnosticsReport(device, Fixtures.setupFresh, Fixtures.NOW)

        assertEquals("Daemon: not connected", report.lines()[3])
        assertEquals("unavailable", report.after("Snapshot:"))
        assertEquals("[]", report.after("Timeline (0):"))
        assertEquals("[]", report.after("Events (0):"))
    }

    @Test
    fun `report flags a daemon this app cannot use`() {
        assertEquals(
            "Daemon: version 2, PID 4242, UID 2000, legacy",
            diagnosticsReport(device, Fixtures.legacy, Fixtures.NOW).lines()[3],
        )
        assertEquals(
            "Daemon: version 2, PID 4242, UID 2000, does not match app",
            diagnosticsReport(device, Fixtures.healthy.copy(appVersionCode = 3), Fixtures.NOW).lines()[3],
        )
    }
}
