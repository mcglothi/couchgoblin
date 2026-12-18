package com.edde746.plezy.data.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Null fields follow the corresponding global Appearance setting. */
@Serializable
data class LibraryView(
    val density: Int? = null,
    val posters: Int? = null,
    val landscape: Int? = null,
    val gap: Int? = null,
) {
    fun overrides(base: Map<String, Int>): Map<String, Int> = buildMap {
        putAll(base)
        density?.let { put("library.density", it) }
        posters?.let { put("library.poster", it) }
        landscape?.let { put("library.landscape", it) }
        gap?.let { put("grid.gap", it) }
    }

    fun valid() = (density == null || density in 50..200) && (gap == null || gap in 0..32) &&
        (posters == null || posters in 75..150) && (landscape == null || landscape in 75..150)
}

@Serializable
data class ViewPreferences(
    val libraries: Map<String, LibraryView> = emptyMap(),
    val cast: Boolean = true,
    val extras: Boolean = true,
    val related: Boolean = true,
    val buttons: List<String> = defaultButtons,
) {
    fun valid() = libraries.size <= 500 && libraries.all { (key, value) ->
        key.isNotBlank() && key.length <= 1024 && value.valid()
    } && buttons.size == defaultButtons.size && buttons.toSet() == defaultButtons.toSet()

    fun revision() = Json.encodeToString(serializer(), this).fold(17L) { h, c -> h * 31 + c.code }.toString()

    companion object {
        val defaultButtons = listOf("options", "audio", "subtitles", "chapters", "queue")
    }
}
