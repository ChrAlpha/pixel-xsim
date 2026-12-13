package dev.chralpha.pixelxsim.adb

import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessCommandBuilderTest {
    @Test
    fun launchScriptFindsApkAndDetachesAppProcess() {
        val command = WirelessCommandBuilder.buildDaemonLaunchScript("dev.chralpha.pixelxsim", 0, 10000)
        assertTrue(command.startsWith("APK=$(pm path dev.chralpha.pixelxsim"))
        assertTrue(command.contains("setsid env CLASSPATH=\"\$APK\""))
        assertTrue(
            command.contains(
                "dev.chralpha.pixelxsim.daemon.XsimDaemon --pkg dev.chralpha.pixelxsim --user 0 --version 10000",
            ),
        )
        assertTrue(command.contains("echo OK:LAUNCHED"))
    }

    @Test
    fun usbCommandIsOneQuotedAdbShellInvocation() {
        val command = WirelessCommandBuilder.buildUsbAdbCommand("dev.chralpha.pixelxsim", 10, 10000)
        assertTrue(command.startsWith("adb shell '"))
        assertTrue(command.endsWith("'"))
        assertTrue(command.contains("pm path dev.chralpha.pixelxsim"))
        assertTrue(command.contains("setsid"))
        assertTrue(command.contains("--user 10 --version 10000"))
    }
}
