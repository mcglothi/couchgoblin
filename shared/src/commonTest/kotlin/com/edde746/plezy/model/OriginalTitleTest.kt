package com.edde746.plezy.model

import com.edde746.plezy.presentation.browse.toCardUi
import kotlin.test.*

/** Fork: normalized original-language subtitles never repeat the displayed name or expose track artist credits. */
class OriginalTitleTest {
    private fun item(original: String?) = MediaItem("1", BackendKind.PLEX, MediaKind.MOVIE, title = "Spirited Away", originalTitle = original)
    @Test fun distinctOriginalTitleReachesTheFocusPanel() {
        val movie = item("  千と千尋の神隠し  ")
        assertEquals("千と千尋の神隠し", movie.originalTitleSubtitle)
        assertEquals(movie.originalTitleSubtitle, movie.toCardUi(null).originalTitle)
        assertEquals(movie.originalTitleSubtitle, movie.copy(kind = MediaKind.SHOW).originalTitleSubtitle)
    }
    @Test fun nullBlankAndDuplicateTitlesDoNotAddALine() {
        for (title in listOf(null, "", "  ", "Spirited Away", " spirited away ")) assertNull(item(title).originalTitleSubtitle)
        assertNull(item("Track artist").copy(kind = MediaKind.TRACK).originalTitleSubtitle)
    }
    @Test fun searchKeepsMatchesWhoseLocalizedTitleDoesNotMatch() {
        val movie = item("千と千尋の神隠し")
        assertEquals(listOf(movie), rankMediaSearchResults(listOf(movie), "千と千尋"))
    }
}
