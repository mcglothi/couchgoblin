package com.edde746.plezy.presentation.libraries

import com.edde746.plezy.model.*
import com.edde746.plezy.strings.T

/** Fork: chips edit the same clauses as the filter sheet; multiple genres retain its OR semantics. */
data class LibraryQuickFilter(val id: String, val title: String, val field: String, val value: String) {
    fun selected(filters: List<LibraryFilter>): Boolean = filters.any {
        it.field == field && it.op == LibraryFilterOperator.IS && value in it.values
    }

    fun toggle(filters: List<LibraryFilter>): List<LibraryFilter> {
        // Selecting a positive chip replaces a conflicting exclusion, retaining unrelated fields.
        val base = if (isFilterExcluded(filters, field)) filters.filterNot { it.field == field } else filters
        return toggleFilterValue(base, field, value, exclude = false)
    }
}

/** Fork: expose only server-supported quality filters; Jellyfin has Is4K but no HDR query parameter. */
internal fun libraryQuickFilters(backend: BackendKind, fields: List<MediaFilter>, genres: List<LibraryGenre>): List<LibraryQuickFilter> = buildList {
    if (fields.any { it.filter == MediaFilterField.UNWATCHED }) add(LibraryQuickFilter("unwatched", T.libraries.filterCategories.unwatched, MediaFilterField.UNWATCHED, "1"))
    val resolution = fields.firstOrNull { it.filter in setOf("resolution", "videoResolution") }?.filter
        ?: "videoResolution".takeIf { backend != BackendKind.PLEX }
    if (resolution != null) add(LibraryQuickFilter("4k", T.smartHome.fourK, resolution, "4k"))
    if (backend == BackendKind.PLEX && fields.any { it.filter == "hdr" }) add(LibraryQuickFilter("hdr", T.smartHome.hdr, "hdr", "1"))
    // Server counts rank the most common genres; curated category order is retained when counts are absent.
    genres.sortedByDescending { it.itemCount ?: 0 }.take(6).forEach { genre ->
        add(LibraryQuickFilter("genre/${genre.filterValue}", genre.title, MediaFilterField.GENRE, genre.filterValue))
    }
}
