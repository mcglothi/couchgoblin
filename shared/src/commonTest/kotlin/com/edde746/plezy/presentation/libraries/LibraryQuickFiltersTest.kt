package com.edde746.plezy.presentation.libraries

import com.edde746.plezy.model.*
import com.edde746.plezy.plex.plexLibraryQueryParameters
import com.edde746.plezy.jellyfin.JellyfinLibraryQueryTranslator
import kotlin.test.*

/** Fork: quality chips use native server parameters and preserve filter-sheet selections. */
class LibraryQuickFiltersTest {
    private val fields = listOf(MediaFilter("unwatched", "Unwatched"), MediaFilter("resolution", "Resolution"), MediaFilter("hdr", "HDR"))
    @Test fun ranksGenresByServerCountsAndCapsTheChipRow() {
        val genres = (1..12).map { LibraryGenre("Genre $it", "$it", itemCount = it) }
        val chips = libraryQuickFilters(BackendKind.PLEX, fields, genres)
        assertEquals(listOf("unwatched", "4k", "hdr") + (12 downTo 7).map { "genre/$it" }, chips.map { it.id })
        assertEquals(listOf("resolution" to "4k", "hdr" to "1"), chips.drop(1).take(2).map { it.field to it.value })
    }
    @Test fun unsupportedHdrDoesNotAppearOnJellyfinOrOnAnOlderPlexSchema() {
        assertEquals(listOf("unwatched", "4k"), libraryQuickFilters(BackendKind.JELLYFIN, fields, emptyList()).map { it.id })
        assertEquals(listOf("unwatched"), libraryQuickFilters(BackendKind.PLEX, fields.take(1), emptyList()).map { it.id })
    }
    @Test fun togglesAreSharedWithSheetAndKeepOtherGenresSortAndFields() {
        val chip = LibraryQuickFilter("genre/Drama", "Drama", "genre", "Drama")
        val filters = listOf(LibraryFilter("year", listOf("2024")), LibraryFilter("genre", listOf("Comedy")))
        val selected = chip.toggle(filters)
        assertTrue(chip.selected(selected))
        assertEquals(listOf("Comedy", "Drama"), selectedFilterValues(selected, "genre"))
        assertEquals(filters, chip.toggle(selected))
        val excluded = listOf(LibraryFilter("genre", listOf("Drama"), LibraryFilterOperator.IS_NOT))
        assertFalse(chip.selected(excluded))
        assertEquals(listOf(LibraryFilter("genre", listOf("Drama"))), chip.toggle(excluded))
    }
    @Test fun qualityFiltersTranslateToNativeWireParameters() {
        val plex = libraryQuickFilters(BackendKind.PLEX, fields, emptyList()).flatMap { listOf(LibraryFilter(it.field, listOf(it.value))) }
        val params = plexLibraryQueryParameters(LibraryQuery(filters = plex)).toMap()
        assertEquals("1", params["unwatched"])
        assertEquals("4k", params["resolution"])
        assertEquals("1", params["hdr"])
        val jellyfin = libraryQuickFilters(BackendKind.JELLYFIN, fields.take(1), emptyList()).map { LibraryFilter(it.field, listOf(it.value)) }
        val wire = JellyfinLibraryQueryTranslator("user", "library", "UserData").toQueryParameters(LibraryQuery(filters = jellyfin))
        assertEquals("true", wire["Is4K"])
        assertEquals("IsUnplayed", wire["Filters"])
    }
}
