package com.edde746.plezy.presentation.libraries

import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.copyIdentityKeys

/** Fork: compact duplicate slots while keeping paging offsets in the server's coordinate system.
 * Only small identity sets survive page eviction; media payloads remain under PagedItems' budget.
 */
internal class DuplicateGridSlots {
    private val identities = mutableMapOf<Int, Set<String>>()
    private var removed = emptyList<Int>()
    fun clear() { identities.clear(); removed = emptyList() }
    fun observe(items: Map<Int, MediaItem>, enabled: Boolean) {
        if (!enabled) { clear(); return }
        items.forEach { (slot, item) -> identities[slot] = item.copyIdentityKeys() }
        val parents = identities.keys.associateWith { it }.toMutableMap()
        fun root(slot: Int): Int { var n = slot; while (parents[n] != n) n = parents.getValue(n); return n }
        val owners = HashMap<String, Int>()
        for ((slot, keys) in identities.entries.sortedBy { it.key }) {
            for (key in keys) {
                val prior = owners.getOrPut(key) { slot }.takeIf { it != slot } ?: continue
                val a = root(prior); val b = root(slot)
                parents[maxOf(a, b)] = minOf(a, b)
            }
        }
        removed = identities.keys.filter { root(it) != it }.sorted()
    }
    fun sourceIndex(displayIndex: Int): Int {
        var source = displayIndex
        for (slot in removed) { if (slot > source) break; source++ }
        return source
    }
    fun displayPosition(source: Int): Int = source - removed.count { it < source }
    fun displayIndex(source: Int): Int? = if (source in removed) null else displayPosition(source)
    fun total(sourceTotal: Int): Int = sourceTotal - removed.count { it < sourceTotal }
}
