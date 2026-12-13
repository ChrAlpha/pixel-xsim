package dev.chralpha.pixelxsim.daemon

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec

/** A dual-SIM device and app provider for engine tests; counts the expensive reads. */
internal class FakeDevice :
    TelephonyBackend,
    ControlStore,
    ConfigBroker {
    var saved: String? = null
    var storeFailed = false
    var uid = 20000
    var stopped = false
    val auto = mutableMapOf<Int, Boolean>()

    override fun load() = saved

    override fun save(value: String) {
        check(!storeFailed)
        saved = value
    }

    override fun applyCarrierConfig(
        subId: Int,
        overrides: Map<String, Boolean>,
    ) = runCatching { overrideCarrierConfigDirect(subId, overrides) }

    var failClear = false

    val switches = mutableMapOf<Int, Boolean>()
    val switchCalls = mutableListOf<Pair<Int, Boolean>>()
    val config = mutableMapOf<Int, Map<String, Boolean>>()
    var defaultId = 1
    var subs = listOf(SubMeta(1, 0, "data"), SubMeta(2, 1, "calling"))
    var onSetCrossSim: (Int, Boolean) -> Unit = { _, _ -> }
    var exclusions: Result<List<String>> = Result.success(emptyList())
    var exclusionSucceeds = true
    var connectivity = ""
    var exclusionReads = 0
    var failExclusionReadAt = Int.MAX_VALUE

    override fun getDefaultDataSubId() = defaultId

    override fun getActiveSubs() = subs

    override fun readCarrierConfigBooleans(
        subId: Int,
        keys: Set<String>,
    ) = keys.associateWith { config[subId]?.get(it) ?: false }

    override fun isAutoDataSwitchEnabled(subId: Int) = auto[subId] ?: false

    override fun setAutoDataSwitchEnabled(
        subId: Int,
        enabled: Boolean,
    ) {
        auto[subId] = enabled
    }

    override fun isCrossSimCallingEnabled(subId: Int) = switches[subId] ?: false

    override fun setCrossSimCallingEnabled(
        subId: Int,
        enabled: Boolean,
    ) {
        onSetCrossSim(subId, enabled)
        switches[subId] = enabled
        switchCalls += subId to enabled
    }

    /** IMS registration per SIM as (registered, ImsTech code); unregistered when absent. */
    val ims = mutableMapOf<Int, Pair<Boolean, Int>>()
    val radio = mutableMapOf<Int, RadioState>()
    var iwlan = ""

    /** `dumpsys` forks: the expensive part of the detail probe. */
    var dumps = 0

    override fun isImsRegistered(subId: Int) = ims[subId]?.first ?: false

    override fun getImsRegTechnology(subId: Int) = ims[subId]?.second ?: -1

    override fun readRadioState(
        subId: Int,
        slotIndex: Int,
    ) = radio[subId] ?: RadioState()

    override fun readIwlanDump(): String {
        dumps++
        return iwlan
    }

    override fun readConnectivityDump(): String {
        dumps++
        return connectivity
    }

    override fun resolvePackageForUid(uid: Int) =
        if (uid == 10234) CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE else "third.party"

    override fun getGoogleVpnExclusionList(userId: Int): Result<List<String>> {
        exclusionReads++
        return if (exclusionReads >= failExclusionReadAt) {
            Result.failure(IllegalStateException("read failed"))
        } else {
            exclusions
        }
    }

    override fun setGoogleVpnExclusionList(
        userId: Int,
        packages: List<String>,
    ): Boolean {
        if (exclusionSucceeds) exclusions = Result.success(packages)
        return exclusionSucceeds
    }

    override fun overrideCarrierConfigDirect(
        subId: Int,
        overrides: Map<String, Boolean>?,
    ) {
        if (overrides == null) check(!failClear) { "clear failed" }
        if (overrides == null) config.remove(subId) else config[subId] = config[subId].orEmpty() + overrides
    }
}
