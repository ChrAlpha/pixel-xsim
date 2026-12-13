package dev.chralpha.pixelxsim.daemon

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec.IWLAN_PACKAGE
import dev.chralpha.pixelxsim.core.model.Change
import dev.chralpha.pixelxsim.core.model.ControlState
import dev.chralpha.pixelxsim.core.model.Setting
import dev.chralpha.pixelxsim.core.model.SimPair

/** Accessed under the engine lock. Boolean changes always target the inverse of the original. */
internal class Configuration(
    private val backend: TelephonyBackend,
    private val user: Int,
    private val store: ControlStore,
    private val onPairChanged: () -> Unit,
) {
    var state = ControlState.decode(store.load())
        private set

    fun save(next: ControlState) {
        if (next == state) return
        store.save(next.encode())
        if (state.pair != next.pair) onPairChanged()
        state = next
    }

    fun confirm(
        data: Int,
        calling: Int,
    ) {
        val defaultData = backend.getDefaultDataSubId()
        val subs = backend.getActiveSubs()
        validate(defaultData, subs)
        val active = subs.map { it.subId }.toSet()
        require(data == defaultData && data in active && calling in active && data != calling) {
            "Select the system data SIM and a different active calling SIM"
        }
        require(state.roles[data] != false && state.roles[calling] != true) {
            "Reset the previous carrier overrides before switching SIM roles"
        }
        val pair = SimPair(data, calling, active)
        if (state.pair != pair) save(state.copy(pair = pair, automatic = false))
    }

    fun validate(
        data: Int = backend.getDefaultDataSubId(),
        subs: List<SubMeta> = backend.getActiveSubs(),
    ): SimPair? {
        val pair = state.pair ?: return null
        if (pair.data == data && pair.active == subs.map { it.subId }.toSet()) return pair
        save(state.copy(pair = null, automatic = false))
        return null
    }

    fun requireActive(
        id: Int,
        removed: Boolean = false,
    ) {
        val subs = backend.getActiveSubs()
        if (!removed) validate(subs = subs)
        check(subs.any { it.subId == id }) { "SIM inactive, retry when available" }
    }

    fun requirePair() = checkNotNull(validate()) { "Confirm the active SIM pair first" }

    private fun read(
        setting: Setting,
        id: Int?,
    ): Boolean =
        checkNotNull(
            when (setting) {
                Setting.AUTO_DATA -> backend.isAutoDataSwitchEnabled(checkNotNull(id))
                Setting.CROSS_SIM -> backend.isCrossSimCallingEnabled(checkNotNull(id))
                Setting.IWLAN_EXCLUSION -> IWLAN_PACKAGE in backend.getGoogleVpnExclusionList(user).getOrThrow()
            },
        ) { "Current value unavailable" }

    private fun write(
        setting: Setting,
        id: Int?,
        value: Boolean,
    ) {
        when (setting) {
            Setting.AUTO_DATA -> backend.setAutoDataSwitchEnabled(checkNotNull(id), value)
            Setting.CROSS_SIM -> backend.setCrossSimCallingEnabled(checkNotNull(id), value)
            Setting.IWLAN_EXCLUSION -> {
                val current = backend.getGoogleVpnExclusionList(user).getOrThrow()
                val updated = if (value) (current + IWLAN_PACKAGE).distinct() else current - IWLAN_PACKAGE
                check(backend.setGoogleVpnExclusionList(user, updated)) { "VPN update failed" }
            }
        }
        check(read(setting, id) == value) { "Write could not be verified" }
    }

    fun change(
        setting: Setting,
        id: Int?,
        value: Boolean,
        pulse: Boolean = false,
    ) {
        val pair = requirePair()
        require(id == null || pair.calling == id) { "Select the confirmed calling SIM" }
        val current = read(setting, id)
        if (current == value) {
            if (pulse) write(setting, id, value)
            return
        }
        val entry = state.changes.find { it.setting == setting && it.subId == id }
        val others = state.changes.filterNot { it == entry }
        val pending = Change(setting, id, current, verified = false)
        if (entry == null || current == entry.original) {
            save(state.copy(changes = others + pending))
        }
        write(setting, id, value)
        val changes =
            if (entry?.original == value) {
                others
            } else {
                others + pending.copy(verified = true)
            }
        save(state.copy(changes = changes))
    }

    fun restore(
        entry: Change,
        removed: Boolean = false,
    ): String {
        entry.subId?.let { requireActive(it, removed) }
        val original = entry.original
        val current = read(entry.setting, entry.subId)
        if (current != original) {
            check(entry.verified) { "Skipped an unverified change" }
            write(entry.setting, entry.subId, original)
        }
        if (!removed) save(state.copy(changes = state.changes - entry))
        return if (current == original) "Already at original value ($original)" else "Restored to $original"
    }
}
