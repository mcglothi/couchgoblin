package com.edde746.plezy.data.settings

import kotlinx.serialization.Serializable

/** Persist IDs only. Temporarily unavailable shelves retain their place, new ones follow server order. */
@Serializable
data class HomeRows(
    val order: List<String> = emptyList(),
    val hidden: List<String> = emptyList(),
    val rules: Map<String, HomeRowRule> = emptyMap(),
) {
    fun ordered(ids: List<String>): List<String> {
        val available = ids.toMutableSet()
        return order.filter { available.remove(it) } + available
    }

    /** A swap only touches available slots. Disconnected servers keep their place. */
    fun move(ids: List<String>, from: Int, to: Int): HomeRows {
        val available = ids.toSet()
        val reordered = ids.toMutableList().apply { add(to, removeAt(from)) }.iterator()
        val slots = (order + ids).distinct()
        return copy(order = slots.map { if (it in available) reordered.next() else it })
    }

    fun <T> visible(items: List<T>, key: (T) -> String): List<T> {
        if (order.isEmpty() && hidden.isEmpty()) return items
        val byId = items.associateBy(key)
        val excluded = hidden.toSet()
        return ordered(byId.keys.toList()).filterNot { it in excluded }.map(byId::getValue)
    }
}

@Serializable
data class HomeRowRule(
    val scale: Int = 100,
    val limit: Int = 0,
    val filter: String = "all",
    val sort: String = "server",
)

@Serializable
data class HomeDesign(val name: String, val layout: HomeLayout)

/** Device-local, excluded from portable exports because shelf IDs can be server specific. */
@Serializable
data class HomeStudio(val rows: HomeRows = HomeRows(), val designs: List<HomeDesign> = emptyList())

/** Device-local layout draft. Presets deliberately exclude playback, sound and library choices. */
@Serializable
data class HomeLayout(
    val posters: Int = 100,
    val landscape: Int = 100,
    val details: Boolean = true,
    val height: Int = 100,
    val shortcuts: Boolean = false,
    val rows: HomeRows = HomeRows(),
    val theme: String? = null,
) {
    companion object {
        val cinema = HomeLayout(120, 115, true, 130)
        val compact = HomeLayout(80, 80, false, 100, true)
    }
}
