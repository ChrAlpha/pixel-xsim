package dev.chralpha.pixelxsim.daemon

import android.app.IInstrumentationWatcher
import android.content.ComponentName
import android.os.Bundle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

fun interface ConfigBroker {
    fun applyCarrierConfig(
        subId: Int,
        overrides: Map<String, Boolean>,
    ): Result<Unit>

    fun clearCarrierConfig(subId: Int): Result<Unit> =
        Result.failure(UnsupportedOperationException("CarrierConfig reset is unavailable"))
}

typealias DirectCarrierConfigFallback = (Int, Map<String, Boolean>?) -> Unit

class InstrumentationConfigBroker(
    private val packageName: String,
    private val userId: Int,
    private val directFallback: DirectCarrierConfigFallback,
) : ConfigBroker {
    private val lock = Any()

    override fun applyCarrierConfig(
        subId: Int,
        overrides: Map<String, Boolean>,
    ): Result<Unit> = launch(subId, overrides)

    override fun clearCarrierConfig(subId: Int): Result<Unit> = launch(subId, null)

    private fun launch(
        subId: Int,
        overrides: Map<String, Boolean>?,
    ): Result<Unit> =
        synchronized(lock) {
            val outcome =
                runCatching {
                    val am = HiddenApiReflector.getService("activity", "android.app.IActivityManager")
                    val connection =
                        Class
                            .forName(
                                "android.app.UiAutomationConnection",
                            ).getDeclaredConstructor()
                            .newInstance()
                    val latch = CountDownLatch(1)
                    var resultCode: Int? = null
                    var result: Bundle? = null
                    val watcher =
                        object : IInstrumentationWatcher.Stub() {
                            override fun instrumentationStatus(
                                name: ComponentName?,
                                resultCode: Int,
                                results: Bundle?,
                            ) = Unit

                            override fun instrumentationFinished(
                                name: ComponentName?,
                                code: Int,
                                results: Bundle?,
                            ) {
                                resultCode =
                                    code
                                result = results
                                latch.countDown()
                            }
                        }
                    val args =
                        Bundle().apply {
                            putInt(XsimContracts.BROKER_ARG_SUB_ID, subId)
                            putBoolean(XsimContracts.BROKER_ARG_CLEAR, overrides == null)
                            putBoolean(XsimContracts.BROKER_ARG_PERSISTENT, false)
                            overrides?.forEach { (key, value) ->
                                putBoolean(key, value)
                            }
                        }
                    val started =
                        try {
                            HiddenApiReflector.startInstrumentationCompat(
                                am,
                                ComponentName(packageName, XsimContracts.BROKER_INSTRUMENTATION_CLASS),
                                XsimContracts.INSTR_FLAG_NO_RESTART,
                                args,
                                watcher,
                                connection,
                                userId,
                            )
                        } catch (failure: SecurityException) {
                            throw failure
                        } catch (failure: Throwable) {
                            return@synchronized runCatching { directFallback(subId, overrides) }
                        }
                    if (!started) return@synchronized runCatching { directFallback(subId, overrides) }
                    check(latch.await(45, TimeUnit.SECONDS)) { "Instrumentation timed out" }
                    check(resultCode == -1) {
                        result?.getString(XsimContracts.BROKER_RESULT_ERROR)
                            ?: "Instrumentation failed"
                    }
                }
            outcome
        }
}
