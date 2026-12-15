package com.edde746.plezy.playback.queue

import com.edde746.plezy.backend.FakeMediaBackend
import com.edde746.plezy.backend.MediaBackend
import com.edde746.plezy.jellyfin.JellyfinSequentialLauncher
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.LibraryPage
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.model.MediaPlaylist
import com.edde746.plezy.plex.PlexClient
import com.edde746.plezy.plex.TEST_SERVER_ID
import com.edde746.plezy.plex.jsonResponse
import com.edde746.plezy.plex.testPlexClient
import com.edde746.plezy.servers.PlaybackStateStore
import com.edde746.plezy.servers.QueueNavigationStatus
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

// Fork: focused tests for Smart shuffle queue construction across shows, seasons, collections, and playlists.
class SmartShuffleLaunchTest {
    private val playback = PlaybackStateStore()
    private val played = mutableListOf<Pair<MediaItem, Boolean>>()

    private fun plex(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): PlexClient =
        testPlexClient(handler, machineIdentifier = "machine-1")

    private fun TestScope.launcher(
        vararg clients: MediaBackend,
        startsFromBeginning: Boolean = false,
        seed: Long = 42L,
        now: Long = 1_000_000L,
        mediaBrowserQueues: (MediaBackend) -> JellyfinSequentialLauncher? = { null },
    ) = PlayQueueLauncher(
        scope = this,
        servers = FakeServers(*clients),
        playbackState = playback,
        shuffleStartsFromBeginning = { startsFromBeginning },
        play = { item, resolve -> played += item to resolve },
        mediaBrowserQueues = mediaBrowserQueues,
        nowSeconds = { now },
        smartShuffleSeed = { seed },
    )

    private fun plexEpisodeJson(
        id: String,
        season: Int,
        index: Int,
        viewCount: Int? = null,
        lastViewedAt: Long? = null,
        subtype: String? = null,
        viewOffset: Long? = null,
    ) = buildString {
        append("""{"ratingKey":"$id","type":"episode","title":"Ep $id","parentIndex":$season,"index":$index,"grandparentRatingKey":"show-1"""")
        viewCount?.let { append(""","viewCount":$it""") }
        lastViewedAt?.let { append(""","lastViewedAt":$it""") }
        subtype?.let { append(""","subtype":"$it"""") }
        viewOffset?.let { append(""","viewOffset":$it""") }
        append("}")
    }

    private fun plexMovieJson(id: String, viewCount: Int? = null, lastViewedAt: Long? = null, viewOffset: Long? = null) = buildString {
        append("""{"ratingKey":"$id","type":"movie","title":"Movie $id"""")
        viewCount?.let { append(""","viewCount":$it""") }
        lastViewedAt?.let { append(""","lastViewedAt":$it""") }
        viewOffset?.let { append(""","viewOffset":$it""") }
        append("}")
    }

    private fun container(vararg rows: String, totalSize: Int = rows.size) =
        """{"MediaContainer":{"size":${rows.size},"totalSize":$totalSize,"Metadata":[${rows.joinToString(",")}]}}"""

    @Test
    fun smartShuffleShowOrdersEpisodesExcludingSpecialsAndExtrasAndUpNextFollowsOrder() = runTest {
        val raw = listOf(
            plexEpisodeJson("special", season = 0, index = 1),
            plexEpisodeJson("extra", season = 1, index = 9, subtype = "clip"),
            plexEpisodeJson("s1e1", season = 1, index = 1, viewCount = 1, lastViewedAt = 999_000),
            plexEpisodeJson("s1e2", season = 1, index = 2, viewCount = 1, lastViewedAt = 100_000),
            plexEpisodeJson("s2e1", season = 2, index = 1),
        )
        val client = plex { request ->
            when (request.url.encodedPath) {
                "/library/metadata/show-1" -> jsonResponse(container("""{"ratingKey":"show-1","type":"show","title":"Show"}"""))
                "/library/metadata/show-1/grandchildren" -> jsonResponse(container(*raw.toTypedArray()))
                else -> error("Unexpected request: ${request.url.encodedPath}")
            }
        }
        val show = MediaItem(
            id = "show-1", backend = BackendKind.PLEX, kind = MediaKind.SHOW, title = "Show",
            serverId = TEST_SERVER_ID, serverName = "Home", libraryId = "2", libraryTitle = "TV Shows",
        )

        val result = launcher(client, seed = 42L, now = 1_000_000L).launchSmartShuffledShow(show).await()

        assertEquals(PlayQueueResult.Success, result)
        assertTrue(playback.isQueueActive)
        assertTrue(playback.isShuffleActive)
        assertEquals("show-1", playback.shuffleContextKey)
        val queuedIds = playback.loadedItems.map { it.id }
        assertEquals(setOf("s1e1", "s1e2", "s2e1"), queuedIds.toSet())
        assertEquals(3, queuedIds.size)
        assertFalse("special" in queuedIds)
        assertFalse("extra" in queuedIds)

        val expectedOrder = smartShuffle(playback.loadedItems.sortedBy { it.id }, seed = 42L, nowSeconds = 1_000_000L).map { it.id }
        // Verify exact smartShuffle ordering over the same input list.
        val fetchedOrder = client.fetchClientSideEpisodeQueue("show-1").orEmpty()
        assertEquals(smartShuffle(fetchedOrder, seed = 42L, nowSeconds = 1_000_000L).map { it.id }, queuedIds)
        assertEquals(queuedIds.first(), played.single().first.id)
        assertEquals(TEST_SERVER_ID, played.single().first.serverId)
        assertEquals("Home", played.single().first.serverName)
        assertEquals("2", played.single().first.libraryId)

        // Up Next continues through the smart-shuffled queue without replacing it with a server queue.
        val episodeQueue = EpisodeQueue(playback, FakeServers(client))
        episodeQueue.onPlayerOpened(played.single().first)
        episodeQueue.ensurePlexShowQueue(played.single().first)
        val adjacent = episodeQueue.loadAdjacent(played.single().first)
        assertEquals(QueueNavigationStatus.FOUND, adjacent.nextStatus)
        assertEquals(queuedIds[1], adjacent.next?.id)
        episodeQueue.onItemChanged(adjacent.next!!)
        val third = episodeQueue.loadAdjacent(adjacent.next!!)
        assertEquals(queuedIds[2], third.next?.id)
        assertTrue(expectedOrder.isNotEmpty())
    }

    @Test
    fun smartShuffleSeasonGathersAllShowSeasonsExcludingSeasonZero() = runTest {
        val raw = listOf(
            plexEpisodeJson("s0e1", season = 0, index = 1),
            plexEpisodeJson("s1e1", season = 1, index = 1),
            plexEpisodeJson("s2e1", season = 2, index = 1),
        )
        val client = plex { request ->
            when (request.url.encodedPath) {
                "/library/metadata/show-1" -> jsonResponse(container("""{"ratingKey":"show-1","type":"show","title":"Show"}"""))
                "/library/metadata/show-1/grandchildren" -> jsonResponse(container(*raw.toTypedArray()))
                else -> error("Unexpected request: ${request.url.encodedPath}")
            }
        }
        val season = MediaItem(
            id = "season-2", backend = BackendKind.PLEX, kind = MediaKind.SEASON, parentId = "show-1",
            serverId = TEST_SERVER_ID, serverName = "Home", libraryId = "2", libraryTitle = "TV Shows",
        )

        val result = launcher(client, seed = 7L, now = 1_000_000L).launchSmartShuffledShow(season).await()

        assertEquals(PlayQueueResult.Success, result)
        assertEquals("show-1", playback.shuffleContextKey)
        assertEquals(setOf("s1e1", "s2e1"), playback.loadedItems.map { it.id }.toSet())
        assertEquals(playback.loadedItems.first(), played.single().first)
    }

    @Test
    fun smartShuffleCollectionExpandsShowsAndSkipsSpecials() = runTest {
        val client = plex { request ->
            when (request.url.encodedPath) {
                "/library/collections/col-1/children" -> jsonResponse(
                    container(
                        plexMovieJson("m1", viewCount = 1, lastViewedAt = 900_000),
                        """{"ratingKey":"show-1","type":"show","title":"Show"}""",
                    ),
                )
                "/library/metadata/show-1" -> jsonResponse(container("""{"ratingKey":"show-1","type":"show","title":"Show"}"""))
                "/library/metadata/show-1/grandchildren" -> jsonResponse(
                    container(
                        plexEpisodeJson("s0e1", season = 0, index = 1),
                        plexEpisodeJson("s1e1", season = 1, index = 1),
                    ),
                )
                else -> error("Unexpected request: ${request.url.encodedPath}")
            }
        }
        val collection = MediaItem(
            id = "col-1", backend = BackendKind.PLEX, kind = MediaKind.COLLECTION, title = "Sci-Fi",
            serverId = TEST_SERVER_ID, libraryId = "1", libraryTitle = "Movies",
        )

        val result = launcher(client, seed = 9L, now = 1_000_000L).launchSmartShuffledCollection(collection).await()

        assertEquals(PlayQueueResult.Success, result)
        assertEquals("col-1", playback.shuffleContextKey)
        assertTrue(playback.isShuffleActive)
        assertEquals(setOf("m1", "s1e1"), playback.loadedItems.map { it.id }.toSet())
        assertEquals(playback.loadedItems.first().id, played.single().first.id)
        val next = playback.getNextEpisode(played.single().first.id)
        assertEquals(playback.loadedItems[1].id, next.item?.id)
    }

    @Test
    fun smartShufflePlaylistDrainsPagesAndHonorsShuffleStartsFromBeginning() = runTest {
        val client = plex { request ->
            when (request.url.encodedPath) {
                "/playlists/12/items" -> jsonResponse(
                    container(
                        plexMovieJson("m1", viewOffset = 12_000),
                        plexMovieJson("m2", viewOffset = 24_000),
                    ),
                )
                else -> error("Unexpected request: ${request.url.encodedPath}")
            }
        }
        val playlist = MediaPlaylist(id = "12", backend = BackendKind.PLEX, title = "Watch", playlistType = "video", serverId = TEST_SERVER_ID)

        val result = launcher(client, startsFromBeginning = true, seed = 11L, now = 1_000_000L)
            .launchSmartShuffledPlaylist(playlist).await()

        assertEquals(PlayQueueResult.Success, result)
        assertEquals("12", playback.shuffleContextKey)
        val launched = played.single().first
        assertEquals(0L, launched.viewOffsetMs)
        assertTrue(playback.isItemInActiveQueue(launched))
        assertEquals(setOf("m1", "m2"), playback.loadedItems.map { it.id }.toSet())
    }

    @Test
    fun mediaBrowserSmartShuffleSupportsShowSeasonCollectionPlaylistAndEmptyFiltering() = runTest {
        val episodes = listOf(
            jfEpisode("s0e1", "series-A").copy(parentIndex = 0),
            jfEpisode("s1e1", "series-A").copy(parentIndex = 1, viewCount = 1, lastViewedAt = 900_000),
            jfEpisode("s2e1", "series-A").copy(parentIndex = 2),
        )
        val colItems = listOf(jfMovie("c1"), jfEpisode("c0", "series-A").copy(parentIndex = 0))
        val plItems = listOf(jfMovie("p1"), jfMovie("p2"))
        val jfLauncher = JellyfinSequentialLauncher(
            fetchPlaylistPage = { _, start, size -> LibraryPage(plItems.drop(start).take(size), plItems.size, start) },
            fetchPlayableDescendants = { colItems },
            fetchPlayableFolderDescendants = { emptyList() },
            fetchClientSideEpisodeQueue = { episodes },
            fetchRandomLibraryVideos = { _, _ -> emptyList() },
            random = Random(1),
        )

        val l = launcher(SeriesBackend(), seed = 5L, now = 1_000_000L, mediaBrowserQueues = { jfLauncher })

        val show = MediaItem(id = "series-A", backend = BackendKind.JELLYFIN, kind = MediaKind.SHOW, serverId = "srv-jf")
        assertEquals(PlayQueueResult.Success, l.launchSmartShuffledShow(show).await())
        assertEquals(setOf("s1e1", "s2e1"), playback.loadedItems.map { it.id }.toSet())

        val season = MediaItem(id = "season-2", backend = BackendKind.JELLYFIN, kind = MediaKind.SEASON, parentId = "series-A", serverId = "srv-jf")
        assertEquals(PlayQueueResult.Success, l.launchSmartShuffledShow(season).await())
        assertEquals(setOf("s1e1", "s2e1"), playback.loadedItems.map { it.id }.toSet())

        val collection = MediaItem(id = "col-jf", backend = BackendKind.JELLYFIN, kind = MediaKind.COLLECTION, serverId = "srv-jf")
        assertEquals(PlayQueueResult.Success, l.launchSmartShuffledCollection(collection).await())
        assertEquals(listOf("c1"), playback.loadedItems.map { it.id })

        val playlist = MediaPlaylist(id = "pl-jf", backend = BackendKind.JELLYFIN, title = "Mix", playlistType = "video", serverId = "srv-jf")
        assertEquals(PlayQueueResult.Success, l.launchSmartShuffledPlaylist(playlist).await())
        assertEquals(setOf("p1", "p2"), playback.loadedItems.map { it.id }.toSet())

        // Only season 0 specials yields Empty rather than starting playback.
        val specialsOnly = JellyfinSequentialLauncher(
            fetchPlaylistPage = { _, _, _ -> LibraryPage(emptyList(), 0, 0) },
            fetchPlayableDescendants = { emptyList() },
            fetchPlayableFolderDescendants = { emptyList() },
            fetchClientSideEpisodeQueue = { listOf(jfEpisode("s0e1", "series-A").copy(parentIndex = 0)) },
            fetchRandomLibraryVideos = { _, _ -> emptyList() },
        )
        playback.clearShuffle()
        val empty = launcher(SeriesBackend(), mediaBrowserQueues = { specialsOnly }).launchSmartShuffledShow(show).await()
        assertEquals(PlayQueueResult.Empty, empty)
        assertFalse(playback.isQueueActive)
    }

    @Test
    fun smartShuffleRejectsUnsupportedItemKinds() = runTest {
        val backend = FakeMediaBackend("plex")
        val showErr = launcher(backend).launchSmartShuffledShow(MediaItem("m1", BackendKind.PLEX, MediaKind.MOVIE, serverId = "plex")).await()
        assertIs<PlayQueueResult.Error>(showErr)
        val colErr = launcher(backend).launchSmartShuffledCollection(MediaItem("m1", BackendKind.PLEX, MediaKind.MOVIE, serverId = "plex")).await()
        assertIs<PlayQueueResult.Error>(colErr)
    }
}
