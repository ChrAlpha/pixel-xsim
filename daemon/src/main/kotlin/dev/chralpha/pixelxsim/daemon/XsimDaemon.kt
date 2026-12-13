package dev.chralpha.pixelxsim.daemon

import android.os.Binder
import android.os.Looper
import dev.chralpha.pixelxsim.core.model.SelfHealStateMachine

object XsimDaemon {
    internal fun listenForWakeup(publish: () -> Unit) = WakeupListener(onWakeup = publish)

    @JvmStatic fun main(args: Array<String>) {
        val options =
            args
                .toList()
                .chunked(2)
                .filter { it.size == 2 }
                .associate { it[0] to it[1] }
        val pkg = options["--pkg"] ?: error("--pkg required")
        val user = options["--user"]?.toIntOrNull() ?: 0
        HiddenApiReflector.exemptHiddenApis()
        Looper.prepare()
        val mainLooper = checkNotNull(Looper.myLooper())
        val version = options["--version"]?.toIntOrNull() ?: 1
        val startTimeMs = System.currentTimeMillis()
        val pidGuard =
            PidFileGuard
                .acquire(XsimContracts.DAEMON_PID_FILE, android.os.Process.myPid(), { pid ->
                    runCatching {
                        java.io.File("/proc/$pid/cmdline").readText()
                    }.getOrNull()
                }, { pid, signal -> android.system.Os.kill(pid, signal) })
        val backend = AndroidTelephonyBackend()
        val engine =
            XsimDaemonEngine(
                backend,
                InstrumentationConfigBroker(
                    pkg,
                    user,
                    backend::overrideCarrierConfigDirect,
                ),
                SelfHealStateMachine(),
                expectedAppUid =
                    runCatching {
                        HiddenApiReflector.getPackageUidCompat(pkg, user)
                    }.getOrDefault(0),
                userId = user,
                versionCode = version,
                startTimeMs = startTimeMs,
                onShutdown = { mainLooper.quitSafely() },
            )
        val binder =
            object : IXsimDaemon.Stub() {
                override fun getVersionCode() = version

                override fun getPid() = android.os.Process.myPid()

                override fun getUid() = android.os.Process.myUid()

                override fun getStartTimeMillis() = startTimeMs

                override fun isWatchdogEnabled() = engine.isWatchdogEnabled(Binder.getCallingUid())

                override fun setWatchdogEnabled(enabled: Boolean) =
                    engine.setWatchdogEnabled(Binder.getCallingUid(), enabled)

                override fun getStatusJson() = engine.getStatusJson(Binder.getCallingUid())

                override fun runFixAll() = engine.runFixAll(Binder.getCallingUid())

                override fun runKickIwlan() = engine.runKickIwlan(Binder.getCallingUid())

                override fun setIwlanVpnExcluded(excluded: Boolean) =
                    engine.setIwlanVpnExcluded(Binder.getCallingUid(), excluded)

                override fun setSubSwitches(
                    subId: Int,
                    autoDataSwitch: Boolean,
                    crossSim: Boolean,
                ) = engine.setSubSwitches(Binder.getCallingUid(), subId, autoDataSwitch, crossSim)

                override fun getRecentEventsJson() = engine.getRecentEventsJson(Binder.getCallingUid())

                override fun shutdown() = engine.shutdown(Binder.getCallingUid())
            }
        val token = Binder()
        val publisher = BinderPublisher(pkg, user)
        val publish = {
            runCatching {
                val am = HiddenApiReflector.getService("activity", "android.app.IActivityManager")
                publisher.publish(am, binder, token)
            }.onFailure { System.err.println("Binder publication failed: $it") }
            Unit
        }
        val wakeup = listenForWakeup(publish)
        publish()
        engine.startWatchdog()
        Runtime.getRuntime().addShutdownHook(
            Thread {
                wakeup.close()
                pidGuard.release()
            },
        )
        Looper.loop()
        wakeup.close()
        pidGuard.release()
    }
}
