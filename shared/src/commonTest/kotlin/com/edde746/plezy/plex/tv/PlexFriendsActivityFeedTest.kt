package com.edde746.plezy.plex.tv

import com.edde746.plezy.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class PlexFriendsActivityFeedTest {
    private val session = PlexDiscoverSession("fixture-token", "fixture-client")
    private fun feed(available: Boolean = true, load: suspend () -> List<PlexFriendActivity>) = object : PlexFriendsActivityFeed {
        override val available = available
        override suspend fun watching(session: PlexDiscoverSession) = load()
    }
    @Test fun unavailableAndDisabledNeverResolveCredentialsOrCallTheFeed() = runTest {
        val source = feed { error("no network expected") }
        assertEquals(emptyList(), loadPlexFriendsActivity(false, source) { error("no credentials expected") })
        assertEquals(emptyList(), loadPlexFriendsActivity(true, UnavailablePlexFriendsActivityFeed) { error("no credentials expected") })
    }
    @Test fun nonPlexSessionAndFailuresHideTheShelf() = runTest {
        assertEquals(emptyList(), loadPlexFriendsActivity(true, feed { error("no network expected") }) { null })
        assertEquals(emptyList(), loadPlexFriendsActivity(true, feed { throw IllegalStateException("offline") }) { session })
    }
    @Test fun usesActiveUserAndRejectsOtherBackends() = runTest {
        val plex = PlexFriendActivity("Friend", MediaItem("1", BackendKind.PLEX, MediaKind.MOVIE))
        val other = plex.copy(item = plex.item.copy(backend = BackendKind.JELLYFIN))
        val source = object : PlexFriendsActivityFeed {
            override val available = true
            override suspend fun watching(session: PlexDiscoverSession): List<PlexFriendActivity> {
                assertEquals(this@PlexFriendsActivityFeedTest.session, session)
                return listOf(plex, other)
            }
        }
        assertEquals(listOf(plex), loadPlexFriendsActivity(true, source) { session })
    }
    @Test fun cancellationDoesNotBecomeAnEmptySuccess() = runTest {
        assertFailsWith<CancellationException> { loadPlexFriendsActivity(true, feed { throw CancellationException() }) { session } }
    }
}
