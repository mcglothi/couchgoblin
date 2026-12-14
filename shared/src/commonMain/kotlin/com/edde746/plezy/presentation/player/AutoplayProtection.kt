package com.edde746.plezy.presentation.player

/** Counts automatic series transitions since the last viewer interaction. */
internal class AutoplayProtection {
    private var count = 0
    private var lastKey: String? = null

    fun reset() { count = 0; lastKey = null }

    /**
     * Returns true when the next transition needs confirmation. [key] names the episode being moved to: a retry of the
     * same transition (the next file failed to open) is not another episode, so it neither counts nor asks.
     */
    fun shouldAsk(limit: Int, series: Boolean, key: String? = null): Boolean {
        if (!series || limit <= 0) return false
        if (key != null && key == lastKey) return false
        if (count >= limit) return true
        count++
        lastKey = key
        return false
    }
}
