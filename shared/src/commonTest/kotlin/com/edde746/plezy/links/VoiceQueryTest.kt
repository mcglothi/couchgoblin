package com.edde746.plezy.links

import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Fork: `plezy://play?query=` and how a voice request picks its title. */
class VoiceQueryTest {
    private fun item(id: String, kind: MediaKind, title: String) = MediaItem(id = id, backend = BackendKind.PLEX, kind = kind, title = title)

    @Test
    fun aQueryLinkRoundTrips() {
        val link = DeepLink.Play(PlayTarget.Query("The Office"))
        assertEquals(link, DeepLink.parse(link.toUrl()))
        assertEquals(link, DeepLink.parse("plezy://play?query=The%20Office"))
    }

    @Test
    fun aMatchingShowBeatsAnEarlierEpisodeAndALooserTitle() {
        val hits = listOf(
            item("1", MediaKind.EPISODE, "The Office"),
            item("2", MediaKind.MOVIE, "Office Space"),
            item("3", MediaKind.SHOW, "The Office (US)"),
            item("4", MediaKind.SHOW, "The Office"),
        )
        assertEquals("4", bestQueryMatch("the office", hits)?.id)
        // "The" and punctuation don't matter.
        assertEquals("4", bestQueryMatch("Office", hits)?.id)
    }

    @Test
    fun withoutAnExactTitleTheFirstMovieOrShowPlays() {
        val hits = listOf(item("1", MediaKind.EPISODE, "Pilot"), item("2", MediaKind.MOVIE, "Office Space"), item("3", MediaKind.TRACK, "Song"))
        assertEquals("2", bestQueryMatch("office", hits)?.id)
        assertNull(bestQueryMatch("anything", listOf(item("3", MediaKind.TRACK, "Song"))))
    }
}
