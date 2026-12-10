package com.edde746.plezy.presentation.ambient

import com.edde746.plezy.model.*
import com.edde746.plezy.presentation.home.DiscoverState
import kotlin.test.*

/** Fork: idle gates and home selection are shared by desktop, TV and the Android system dream. */
class AmbientTest {
    @Test fun offAndInvalidDurationsNeverActivate() {
        for (minutes in listOf(0, -1, 1, 31)) {
            val idle = AmbientIdle()
            assertFalse(idle.update(0, minutes, true))
            assertFalse(idle.update(9_000_000, minutes, true))
        }
    }

    @Test fun eachDurationRequiresUninterruptedEligibleBrowsing() {
        for (minutes in listOf(5, 10, 15, 30)) {
            val idle = AmbientIdle()
            val deadline = minutes * 60_000L
            assertFalse(idle.update(0, minutes, true))
            assertFalse(idle.update(deadline - 1, minutes, true))
            assertTrue(idle.update(deadline, minutes, true))
            assertTrue(idle.activity(deadline + 1))
            assertFalse(idle.showing)
            assertFalse(idle.activity(deadline + 2))
            assertFalse(idle.update(deadline * 2, minutes, true))
            assertTrue(idle.update(deadline * 2 + 2, minutes, true))
            // Playback, dialogs and backgrounding all use the same eligibility reset.
            assertFalse(idle.update(deadline * 3, minutes, false))
            assertFalse(idle.update(deadline * 5, minutes, true))
            assertTrue(idle.update(deadline * 6, minutes, true))
            assertFalse(idle.update(deadline * 7, 0, true))
        }
    }

    @Test fun changingDurationStartsANewDeadline() {
        val idle = AmbientIdle()
        idle.update(0, 5, true)
        assertTrue(idle.update(300_000, 5, true))
        assertFalse(idle.update(300_000, 10, true))
        assertFalse(idle.update(899_999, 10, true))
        assertTrue(idle.update(900_000, 10, true))
    }

    private fun item(id: String, art: String? = "/$id", server: String = "server") = MediaItem(
        id, BackendKind.PLEX, MediaKind.MOVIE, title = id, artPath = art, serverId = server,
    )
    private fun hub(id: String, vararg items: MediaItem) = MediaHub(id, id, "movie", items.toList())

    @Test fun playlistUsesContinueWatchingThenRecentHubsAndDeduplicatesSeriesArtwork() {
        val episode = item("episode").copy(kind = MediaKind.EPISODE, grandparentArtPath = "/series")
        val home = DiscoverState(
            onDeck = listOf(episode, episode.copy(id = "episode2"), item("missing", null)),
            hubs = listOf(hub("movie.recentlyadded", item("new")), hub("library.tv.recent", item("show")),
                hub("movie.recentlyplayed", item("old")), hub("popular", item("popular")),
                hub("recent", item("sameArt", "/series"), item("otherServer", "/series", "second"))),
        )
        assertEquals(listOf("episode", "new", "show", "otherServer"), ambientItems(home).map { it.id })
        assertEquals(emptyList(), ambientItems(DiscoverState()))
    }

    @Test fun playlistIsBounded() {
        assertEquals(40, ambientItems(DiscoverState(onDeck = (1..100).map { item("$it") })).size)
    }
}
