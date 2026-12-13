package dev.chralpha.pixelxsim.daemon

interface ControlStore {
    /** Returns null only when no state has been saved. Storage failures propagate. */
    fun load(): String?

    fun save(value: String)
}
