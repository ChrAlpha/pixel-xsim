package dev.chralpha.pixelxsim.adb

object WirelessCommandBuilder {
    fun buildDaemonLaunchScript(
        packageName: String,
        userId: Int,
        versionCode: Int,
    ): String {
        require(packageName.matches(Regex("[A-Za-z0-9_.]+")))
        require(userId >= 0 && versionCode >= 0)
        return "APK=$(pm path $packageName | sed -n 's/^package://p' | head -n 1); " +
            "test -n \"${'$'}APK\" || { echo ERROR:APK_NOT_FOUND; exit 1; }; " +
            "(trap '' HUP; setsid env CLASSPATH=\"${'$'}APK\" /system/bin/app_process /system/bin " +
            "dev.chralpha.pixelxsim.daemon.XsimDaemon --pkg $packageName --user $userId " +
            "--version $versionCode </dev/null >/data/local/tmp/pixel_xsim.log 2>&1 &); " +
            "echo OK:LAUNCHED"
    }

    fun buildUsbAdbCommand(
        packageName: String,
        userId: Int,
        versionCode: Int,
    ): String {
        val script = buildDaemonLaunchScript(packageName, userId, versionCode)
        return "adb shell '${script.replace("'", "'\\''")}'"
    }
}
