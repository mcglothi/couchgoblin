package com.edde746.plezy.links

import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Fork: `goblin://play?query=` and how a voice request picks its title. */
class VoiceQueryTest {
    private fun item(id: String, kind: MediaKind, title: String) = MediaItem(id = id, backend = BackendKind.PLEX, kind = kind, title = title)

    @Test
    fun aQueryLinkRoundTrips() {
        val link = DeepLink.Play(PlayTarget.Query("The Office"))
        assertEquals(link, DeepLink.parse(link.toUrl()))
        assertEquals(link, DeepLink.parse("goblin://play?query=The%20Office"))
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

    @Test
    fun `copies of the same title on other servers are found`() {
        val a = MediaItem(id = "1", backend = BackendKind.PLEX, kind = MediaKind.SHOW, title = "Parks and Recreation", year = 2009, serverId = "plex:a")
        val b = MediaItem(id = "9", backend = BackendKind.PLEX, kind = MediaKind.SHOW, title = "Parks and Recreation", year = 2009, serverId = "plex:b")
        val remake = MediaItem(id = "5", backend = BackendKind.PLEX, kind = MediaKind.SHOW, title = "Parks and Recreation", year = 2031, serverId = "plex:b")
        val other = item("7", MediaKind.SHOW, "Parks")
        assertEquals(listOf(a, b), sameTitleCopies(a, listOf(a, other, b, remake)))
        val episode = item("3", MediaKind.EPISODE, "Pilot")
        assertEquals(listOf(episode), sameTitleCopies(episode, listOf(episode, a)))
    }
}
