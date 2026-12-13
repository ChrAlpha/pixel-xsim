package dev.chralpha.pixelxsim.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SimPair(
    val data: Int,
    val calling: Int,
    val active: Set<Int>,
)

@Serializable
enum class Setting { AUTO_DATA, CROSS_SIM, IWLAN_EXCLUSION }

@Serializable
data class Change(
    val setting: Setting,
    val subId: Int?,
    val original: Boolean,
    val verified: Boolean,
)

@Serializable
data class ControlState(
    val pair: SimPair? = null,
    val automatic: Boolean = false,
    val changes: List<Change> = emptyList(),
    val roles: Map<Int, Boolean> = emptyMap(),
) {
    fun encode() = Json.encodeToString(this)

    companion object {
        fun decode(value: String?): ControlState =
            value?.let { Json.decodeFromString<ControlState>(it) } ?: ControlState()
    }
}
