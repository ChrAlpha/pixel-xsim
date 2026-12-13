package dev.chralpha.pixelxsim.broker

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.telephony.CarrierConfigManager
import dev.chralpha.pixelxsim.daemon.XsimContracts
import org.lsposed.hiddenapibypass.HiddenApiBypass

class XsimConfigBrokerInstrumentation : Instrumentation() {
    private var brokerArguments = Bundle.EMPTY

    override fun onCreate(arguments: Bundle?) {
        brokerArguments = arguments ?: Bundle.EMPTY
        runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
        start()
    }

    override fun onStart() {
        val result = runCatching { applyOverride() }
        val output = Bundle()
        if (result.isFailure) output.putString(XsimContracts.BROKER_RESULT_ERROR, result.exceptionOrNull()?.message)
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, output)
    }

    private fun applyOverride() {
        val subId = brokerArguments.getInt(XsimContracts.BROKER_ARG_SUB_ID, -1)
        require(subId >= 0) { "Missing subscription ID" }
        val clear = brokerArguments.getBoolean(XsimContracts.BROKER_ARG_CLEAR, false)
        val persistent = brokerArguments.getBoolean(XsimContracts.BROKER_ARG_PERSISTENT, false)
        val config = if (clear) PersistableBundle() else BrokerBundleCodec.toPersistableBundle(brokerArguments)
        val automation = obtainUiAutomation() ?: error("Unable to obtain UiAutomation")
        try {
            automation.adoptShellPermissionIdentity()
            val manager = checkNotNull(targetContext.getSystemService(CarrierConfigManager::class.java))
            invokeOverride(manager, subId, config, persistent)
        } finally {
            runCatching { automation.dropShellPermissionIdentity() }
        }
    }

    private fun obtainUiAutomation(): UiAutomation? {
        val flags =
            if (Build.VERSION.SDK_INT >= 33) {
                UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES or UiAutomation.FLAG_DONT_USE_ACCESSIBILITY
            } else {
                UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
            }
        repeat(5) { attempt ->
            getUiAutomation(flags)?.let { return it }
            if (attempt < 4) Thread.sleep(500)
        }
        return null
    }

    private fun invokeOverride(
        manager: CarrierConfigManager,
        subId: Int,
        config: PersistableBundle,
        persistent: Boolean,
    ) {
        val overload =
            manager.javaClass.methods.firstOrNull { method ->
                method.name == "overrideConfig" &&
                    method.parameterTypes.contentEquals(
                        arrayOf(
                            Int::class.javaPrimitiveType,
                            PersistableBundle::class.java,
                            Boolean::class.javaPrimitiveType,
                        ),
                    )
            }
        if (overload != null) {
            try {
                overload.invoke(manager, subId, config, persistent)
            } catch (failure: java.lang.reflect.InvocationTargetException) {
                if (persistent && failure.targetException is SecurityException) {
                    overload.invoke(manager, subId, config, false)
                } else {
                    throw failure.targetException
                }
            }
            return
        }
        val fallback =
            manager.javaClass.methods.firstOrNull { method ->
                method.name == "overrideConfig" &&
                    method.parameterTypes.contentEquals(
                        arrayOf(Int::class.javaPrimitiveType, PersistableBundle::class.java),
                    )
            } ?: error("CarrierConfigManager.overrideConfig is unavailable")
        fallback.invoke(manager, subId, config)
    }
}
