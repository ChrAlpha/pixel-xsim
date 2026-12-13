package dev.chralpha.pixelxsim.daemon

import android.os.PersistableBundle
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class SubMeta(
    val subId: Int,
    val slotIndex: Int,
    val displayName: String,
    /** The carrier name the system shows for this subscription; null when unavailable. */
    val carrierName: String? = null,
)

/** Radio facts from ServiceState and SignalStrength. Unknown values stay null or 0 (`NETWORK_TYPE_UNKNOWN`). */
data class RadioState(
    val roaming: Boolean? = null,
    val dataNetworkType: Int = 0,
    val voiceNetworkType: Int = 0,
    val signalLevel: Int? = null,
)

interface TelephonyBackend {
    fun getDefaultDataSubId(): Int

    fun getActiveSubs(): List<SubMeta>

    fun readCarrierConfigBooleans(
        subId: Int,
        keys: Set<String>,
    ): Map<String, Boolean?>

    fun isAutoDataSwitchEnabled(subId: Int): Boolean?

    fun setAutoDataSwitchEnabled(
        subId: Int,
        enabled: Boolean,
    )

    fun isCrossSimCallingEnabled(subId: Int): Boolean?

    fun setCrossSimCallingEnabled(
        subId: Int,
        enabled: Boolean,
    )

    fun isImsRegistered(subId: Int): Boolean?

    fun getImsRegTechnology(subId: Int): Int

    /** Never throws; failures read as unknown. */
    fun readRadioState(
        subId: Int,
        slotIndex: Int,
    ): RadioState

    fun readIwlanDump(): String

    fun readConnectivityDump(): String

    fun resolvePackageForUid(uid: Int): String?

    fun getGoogleVpnExclusionList(userId: Int): Result<List<String>>

    fun setGoogleVpnExclusionList(
        userId: Int,
        packages: List<String>,
    ): Boolean

    fun overrideCarrierConfigDirect(
        subId: Int,
        overrides: Map<String, Boolean>?,
    )
}

class AndroidTelephonyBackend(
    private val service: (String, String) -> Any = HiddenApiReflector::getService,
) : TelephonyBackend {
    private val uidPackages = ConcurrentHashMap<Int, String?>()

    override fun getDefaultDataSubId(): Int =
        HiddenApiReflector.invokeCompat(
            service("isub", "com.android.internal.telephony.ISub"),
            "getDefaultDataSubId",
        ) as Int

    override fun getActiveSubs(): List<SubMeta> {
        val sub = service("isub", "com.android.internal.telephony.ISub")
        val ids = (
            runCatching { HiddenApiReflector.invokeCompat(sub, "getActiveSubIdList", false) as? IntArray }.getOrNull()
                ?: (
                    runCatching { HiddenApiReflector.invokeCompat(sub, "getActiveSubIdList") as? IntArray }.getOrNull()
                        ?: intArrayOf()
                )
        )
        val info =
            runCatching {
                HiddenApiReflector.invokeFilled(sub, "getActiveSubscriptionInfoList") as? List<*>
            }.getOrNull().orEmpty()
        return ids.map { id ->
            val item =
                info.firstOrNull {
                    runCatching {
                        HiddenApiReflector.invokeCompat(it!!, "getSubscriptionId") as Int ==
                            id
                    }.getOrDefault(false)
                }
            val slot =
                item?.let { runCatching { HiddenApiReflector.invokeCompat(it, "getSimSlotIndex") as Int }.getOrNull() }
                    ?: -1
            val name =
                item?.let {
                    runCatching {
                        HiddenApiReflector
                            .invokeCompat(
                                it,
                                "getDisplayName",
                            ).toString()
                    }.getOrNull()
                }
                    ?: "SIM $id"
            val carrier =
                item?.let {
                    runCatching { HiddenApiReflector.invokeCompat(it, "getCarrierName")?.toString() }.getOrNull()
                }
            SubMeta(id, slot, name, carrier?.takeIf { it.isNotBlank() })
        }
    }

    override fun readCarrierConfigBooleans(
        subId: Int,
        keys: Set<String>,
    ): Map<String, Boolean?> {
        val loader = service("carrier_config", "com.android.internal.telephony.ICarrierConfigLoader")
        val carrierPackage =
            runCatching {
                HiddenApiReflector.invokeCompat(loader, "getDefaultCarrierServicePackageName", subId) as String
            }.recoverCatching {
                HiddenApiReflector.invokeCompat(loader, "getDefaultCarrierServicePackageName") as String
            }.getOrNull() ?: "com.android.shell"
        val bundle =
            runCatching {
                HiddenApiReflector.invokeCompat(
                    loader,
                    "getConfigForSubIdWithFeature",
                    subId,
                    carrierPackage,
                    null,
                )
            }.getOrNull()
                ?: runCatching {
                    HiddenApiReflector.invokeCompat(
                        loader,
                        "getConfigForSubId",
                        subId,
                        carrierPackage,
                    )
                }.getOrNull()
                ?: HiddenApiReflector.invokeCompat(loader, "getConfigForSubId", subId)
        return keys.associateWith { key ->
            if (runCatching {
                    HiddenApiReflector.invokeCompat(bundle!!, "containsKey", key) as Boolean
                }.getOrDefault(false)
            ) {
                HiddenApiReflector.invokeCompat(bundle!!, "getBoolean", key) as Boolean
            } else {
                null
            }
        }
    }

    override fun isAutoDataSwitchEnabled(subId: Int): Boolean? =
        runCatching {
            HiddenApiReflector.invokeCompat(
                service("phone", "com.android.internal.telephony.ITelephony"),
                "isMobileDataPolicyEnabled",
                subId,
                CarrierConfigSpec.MOBILE_DATA_POLICY_AUTO_DATA_SWITCH,
            ) as Boolean
        }.getOrNull()

    override fun setAutoDataSwitchEnabled(
        subId: Int,
        enabled: Boolean,
    ) {
        HiddenApiReflector.invokeCompat(
            service("phone", "com.android.internal.telephony.ITelephony"),
            "setMobileDataPolicyEnabled",
            subId,
            CarrierConfigSpec.MOBILE_DATA_POLICY_AUTO_DATA_SWITCH,
            enabled,
        )
    }

    override fun isCrossSimCallingEnabled(subId: Int): Boolean? =
        runCatching {
            HiddenApiReflector.invokeCompat(
                service("phone", "com.android.internal.telephony.ITelephony"),
                "isCrossSimCallingEnabledByUser",
                subId,
            ) as Boolean
        }.getOrNull()

    override fun setCrossSimCallingEnabled(
        subId: Int,
        enabled: Boolean,
    ) {
        HiddenApiReflector.invokeCompat(
            service("phone", "com.android.internal.telephony.ITelephony"),
            "setCrossSimCallingEnabled",
            subId,
            enabled,
        )
    }

    override fun isImsRegistered(subId: Int): Boolean? {
        val tel = service("phone", "com.android.internal.telephony.ITelephony")
        return runCatching {
            HiddenApiReflector.invokeCompat(tel, "isImsRegisteredForSubscriber", subId) as Boolean
        }.getOrNull()
            ?: runCatching { HiddenApiReflector.invokeCompat(tel, "isImsRegistered", subId) as Boolean }.getOrNull()
    }

    override fun getImsRegTechnology(subId: Int): Int =
        runCatching {
            HiddenApiReflector.invokeCompat(
                service("phone", "com.android.internal.telephony.ITelephony"),
                "getImsRegTechnologyForMmTel",
                subId,
            ) as Int
        }.getOrDefault(-1)

    override fun readRadioState(
        subId: Int,
        slotIndex: Int,
    ): RadioState {
        val tel =
            runCatching { service("phone", "com.android.internal.telephony.ITelephony") }.getOrNull()
                ?: return RadioState()
        val pkg = "com.android.shell"

        fun call(
            method: String,
            vararg args: Any?,
        ) = runCatching { HiddenApiReflector.invokeCompat(tel, method, *args) }.getOrNull()
        // Renouncing location access skips the location check (and its app-op note) on every probe. The sanitized
        // state drops the network operator name, which comes from the subscription's carrier name instead.
        // Android 16 reads ServiceState by slot; earlier releases by subscription.
        val state =
            slotIndex.takeIf { it >= 0 }?.let { call("getServiceStateForSlot", it, true, true, pkg, null) }
                ?: call("getServiceStateForSubscriber", subId, true, true, pkg, null)
                ?: call("getServiceStateForSubscriber", subId, pkg, null)
        val signal = call("getSignalStrength", subId)
        return RadioState(
            roaming = read(state, "getRoaming") as? Boolean,
            dataNetworkType =
                (read(state, "getDataNetworkType") ?: call("getDataNetworkTypeForSubscriber", subId, pkg, null)) as? Int
                    ?: 0,
            voiceNetworkType =
                (
                    read(
                        state,
                        "getVoiceNetworkType",
                    ) ?: call("getVoiceNetworkTypeForSubscriber", subId, pkg, null)
                ) as? Int
                    ?: 0,
            signalLevel = read(signal, "getLevel") as? Int,
        )
    }

    private fun read(
        target: Any?,
        getter: String,
    ): Any? = target?.let { runCatching { HiddenApiReflector.invokeCompat(it, getter) }.getOrNull() }

    override fun readIwlanDump(): String = command("dumpsys", "activity", "service", "com.google.android.iwlan")

    override fun readConnectivityDump(): String = command("dumpsys", "connectivity")

    private fun command(vararg args: String): String {
        val output = java.io.File.createTempFile("xsim-dump", ".txt")
        try {
            val process = ProcessBuilder(*args).redirectErrorStream(true).redirectOutput(output).start()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                process.waitFor(1, TimeUnit.SECONDS)
                return ""
            }
            return output.readText()
        } finally {
            output.delete()
        }
    }

    override fun resolvePackageForUid(uid: Int): String? =
        uidPackages.computeIfAbsent(uid) {
            runCatching {
                HiddenApiReflector.invokeCompat(
                    service("package", "android.content.pm.IPackageManager"),
                    "getPackagesForUid",
                    uid,
                ) as? Array<*>
            }.getOrNull()?.firstOrNull()?.toString()
                ?: "uid $uid"
        }

    override fun getGoogleVpnExclusionList(userId: Int): Result<List<String>> =
        runCatching {
            (
                HiddenApiReflector.invokeCompat(
                    service("vpn_management", "android.net.IVpnManager"),
                    "getAppExclusionList",
                    userId,
                    CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE,
                ) as List<*>
            ).map { it as String }
        }

    override fun setGoogleVpnExclusionList(
        userId: Int,
        packages: List<String>,
    ): Boolean =
        runCatching {
            HiddenApiReflector.invokeCompat(
                service("vpn_management", "android.net.IVpnManager"),
                "setAppExclusionList",
                userId,
                CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE,
                packages,
            ) as Boolean
        }.getOrDefault(false)

    override fun overrideCarrierConfigDirect(
        subId: Int,
        overrides: Map<String, Boolean>?,
    ) {
        val bundle =
            overrides?.let { values ->
                PersistableBundle().apply {
                    values.forEach { (key, value) -> putBoolean(key, value) }
                }
            }
        HiddenApiReflector.invokeCompat(
            service("carrier_config", "com.android.internal.telephony.ICarrierConfigLoader"),
            "overrideConfig",
            subId,
            bundle,
            false,
        )
    }
}
