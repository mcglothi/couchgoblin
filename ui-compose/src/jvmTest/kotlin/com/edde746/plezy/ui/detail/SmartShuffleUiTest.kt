package com.edde746.plezy.ui.detail

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.edde746.plezy.backend.MediaBackend
import com.edde746.plezy.jellyfin.JellyfinSequentialLauncher
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.LibraryPage
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.model.MediaPlaylist
import com.edde746.plezy.model.ServerId
import com.edde746.plezy.playback.queue.PlayQueueLauncher
import com.edde746.plezy.presentation.browse.CardOptions
import com.edde746.plezy.presentation.browse.QueueLaunch
import com.edde746.plezy.presentation.detail.CollectionStore
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.playlists.PlaylistDetailStore
import com.edde746.plezy.servers.OnlineServers
import com.edde746.plezy.servers.PlaybackStateStore
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.TvFrame
import com.edde746.plezy.ui.playlists.PlaylistPage
import com.edde746.plezy.ui.probe.FocusedProbe
import com.edde746.plezy.ui.probe.LocalLayoutProbe
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow

// Fork: TV D-pad UI tests proving Smart shuffle exists and launches smart-shuffled queues on show, season, collection, and playlist screens.
@OptIn(ExperimentalTestApi::class)
class SmartShuffleUiTest {
    private val probe = FocusedProbe()
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun stubBackend(serverId: String, handler: (String, Array<Any?>?) -> Any? = { _, _ -> null }): MediaBackend =
        Proxy.newProxyInstance(MediaBackend::class.java.classLoader, arrayOf(MediaBackend::class.java)) { proxy, method, args ->
            when {
                method.name.startsWith("getServerId") -> serverId
                method.name == "toString" -> "SmartShuffleBackend($serverId)"
                method.name == "hashCode" -> System.identityHashCode(proxy)
                method.name == "equals" -> proxy === args?.firstOrNull()
                else -> handler(method.name, args)
            }
        } as MediaBackend

    private fun launcher(
        server: MediaBackend,
        playback: PlaybackStateStore,
        played: MutableList<MediaItem>,
        episodes: List<MediaItem> = emptyList(),
        collectionItems: List<MediaItem> = emptyList(),
        playlistItems: List<MediaItem> = emptyList(),
    ): PlayQueueLauncher {
        val jf = JellyfinSequentialLauncher(
            fetchPlaylistPage = { _, start, size -> LibraryPage(playlistItems.drop(start).take(size), playlistItems.size, start) },
            fetchPlayableDescendants = { collectionItems },
            fetchPlayableFolderDescendants = { emptyList() },
            fetchClientSideEpisodeQueue = { episodes },
            fetchRandomLibraryVideos = { _, _ -> emptyList() },
        )
        val map = mapOf(server.serverId to server)
        val servers = object : OnlineServers {
            override val onlineClients: Map<ServerId, MediaBackend> = map
            override val visibleOnlineClients: Map<ServerId, MediaBackend> = map
            override val changes = emptyFlow<Unit>()
            override fun client(serverId: ServerId): MediaBackend? = map[serverId]
        }
        return PlayQueueLauncher(
            scope = scope,
            servers = servers,
            playbackState = playback,
            shuffleStartsFromBeginning = { false },
            play = { item, _ -> played += item },
            mediaBrowserQueues = { jf },
            nowSeconds = { 1_000_000L },
            smartShuffleSeed = { 42L },
        )
    }

    @Test
    fun showDetailSmartShuffleActionExistsOnTvAndStartsSmartShuffledQueue() = runComposeUiTest {
        val playback = PlaybackStateStore()
        val played = mutableListOf<MediaItem>()
        val episodes = listOf(
            MediaItem(id = "s0e1", backend = BackendKind.JELLYFIN, kind = MediaKind.EPISODE, title = "Special", parentIndex = 0, index = 1, grandparentId = "show", serverId = DetailFixture.SERVER),
            MediaItem(id = "s1e1", backend = BackendKind.JELLYFIN, kind = MediaKind.EPISODE, title = "Ep 1", parentIndex = 1, index = 1, grandparentId = "show", serverId = DetailFixture.SERVER, viewCount = 1, lastViewedAt = 999_000),
            MediaItem(id = "s2e1", backend = BackendKind.JELLYFIN, kind = MediaKind.EPISODE, title = "Ep 2", parentIndex = 2, index = 1, grandparentId = "show", serverId = DetailFixture.SERVER),
        )
        val queueLauncher = launcher(stubBackend(DetailFixture.SERVER), playback, played, episodes = episodes)
        val fixture = DetailFixture.show(tv = true, onSmartShuffle = queueLauncher::launchSmartShuffledShow)

        setContent {
            CompositionLocalProvider(LocalLayoutProbe provides probe) {
                TvFrame {
                    val state by fixture.store.state.collectAsState()
                    DetailContent(state, fixture.intents)
                }
            }
        }
        waitForIdle()

        // Navigate by D-pad from episodes -> seasons -> Play -> Shuffle -> Smart shuffle.
        press(Key.DirectionUp)
        press(Key.DirectionUp)
        assertEquals("detail.play", probe.focused)
        press(Key.DirectionRight)
        assertEquals("detail.shuffle", probe.focused)
        press(Key.DirectionRight)
        assertEquals("detail.smartShuffle", probe.focused)
        onNodeWithText(T.discover.helpSmartShuffle).assertIsDisplayed()

        press(Key.DirectionCenter)
        assertTrue(playback.isQueueActive)
        assertTrue(playback.isShuffleActive)
        assertEquals(setOf("s1e1", "s2e1"), playback.loadedItems.map { it.id }.toSet())
        assertFalse("s0e1" in playback.loadedItems.map { it.id })
        assertEquals(playback.loadedItems.first().id, played.single().id)
    }

    @Test
    fun seasonChipMenuOffersSmartShuffleAndStartsSmartShuffledQueue() = runComposeUiTest {
        val playback = PlaybackStateStore()
        val played = mutableListOf<MediaItem>()
        val episodes = listOf(
            MediaItem(id = "s0e1", backend = BackendKind.JELLYFIN, kind = MediaKind.EPISODE, title = "Special", parentIndex = 0, index = 1, grandparentId = "show", serverId = DetailFixture.SERVER),
            MediaItem(id = "s1e1", backend = BackendKind.JELLYFIN, kind = MediaKind.EPISODE, title = "Ep 1", parentIndex = 1, index = 1, grandparentId = "show", serverId = DetailFixture.SERVER),
            MediaItem(id = "s2e1", backend = BackendKind.JELLYFIN, kind = MediaKind.EPISODE, title = "Ep 2", parentIndex = 2, index = 1, grandparentId = "show", serverId = DetailFixture.SERVER),
        )
        val queueLauncher = launcher(stubBackend(DetailFixture.SERVER), playback, played, episodes = episodes)
        val fixture = DetailFixture.show(
            tv = true,
            onSmartShuffle = queueLauncher::launchSmartShuffledShow,
            onLaunchQueue = { launch ->
                val show = launch as QueueLaunch.ShuffledShow
                if (show.smart) queueLauncher.launchSmartShuffledShow(show.item) else queueLauncher.launchShuffledShow(show.item)
            },
        )

        setContent {
            CompositionLocalProvider(LocalLayoutProbe provides probe) {
                TvFrame {
                    val state by fixture.store.state.collectAsState()
                    DetailContent(state, fixture.intents)
                }
            }
        }
        waitForIdle()

        press(Key.DirectionUp)
        assertEquals("detail.season.0", probe.focused)
        onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }
        waitForIdle()

        val menu = assertNotNull(fixture.menu.menu.value)
        val entry = assertNotNull(menu.entries.firstOrNull { it.label == T.mediaMenu.smartShuffle })
        runOnIdle { fixture.menu.select(entry.id) }
        waitForIdle()

        assertTrue(playback.isQueueActive)
        assertTrue(playback.isShuffleActive)
        assertEquals(setOf("s1e1", "s2e1"), playback.loadedItems.map { it.id }.toSet())
        assertEquals(playback.loadedItems.first().id, played.single().id)
    }

    @Test
    fun collectionSmartShuffleActionIsReachableByDpadAndStartsQueue() = runComposeUiTest {
        val serverId = "jf"
        val collectionItem = MediaItem(id = "col-1", backend = BackendKind.JELLYFIN, kind = MediaKind.COLLECTION, title = "Saga", serverId = serverId, childCount = 2)
        val movies = listOf(
            MediaItem(id = "m1", backend = BackendKind.JELLYFIN, kind = MediaKind.MOVIE, title = "Movie 1", serverId = serverId),
            MediaItem(id = "m2", backend = BackendKind.JELLYFIN, kind = MediaKind.MOVIE, title = "Movie 2", serverId = serverId),
        )
        val server = stubBackend(serverId) { name, _ ->
            when (name) {
                "fetchItem" -> collectionItem
                "fetchCollectionPage" -> LibraryPage(movies, totalCount = movies.size)
                else -> null
            }
        }
        val playback = PlaybackStateStore()
        val played = mutableListOf<MediaItem>()
        val queueLauncher = launcher(server, playback, played, collectionItems = movies)
        val store = CollectionStore(
            Route.CollectionDetail(ServerId(serverId), "col-1"),
            server,
            { CardOptions() },
            launchQueue = { col, shuffle -> queueLauncher.launchCollection(col, shuffle) },
            collectionsChanged = emptyFlow(),
            parentScope = scope,
            launchSmartShuffle = queueLauncher::launchSmartShuffledCollection,
        )

        setContent {
            CompositionLocalProvider(LocalLayoutProbe provides probe) {
                TvFrame { CollectionPage(store, onBack = {}, onOpen = {}, onMenu = {}) }
            }
        }
        waitForIdle()

        press(Key.DirectionUp)
        assertEquals("collection.play", probe.focused)
        press(Key.DirectionRight)
        assertEquals("collection.shuffle", probe.focused)
        press(Key.DirectionRight)
        assertEquals("collection.smartShuffle", probe.focused)
        press(Key.DirectionCenter)

        assertTrue(playback.isQueueActive)
        assertTrue(playback.isShuffleActive)
        assertEquals("col-1", playback.shuffleContextKey)
        assertEquals(setOf("m1", "m2"), playback.loadedItems.map { it.id }.toSet())
        assertEquals(playback.loadedItems.first().id, played.single().id)
    }

    @Test
    fun playlistSmartShuffleActionIsReachableByDpadAndStartsQueue() = runComposeUiTest {
        val serverId = "jf"
        val playlistMeta = MediaPlaylist(id = "pl-1", backend = BackendKind.JELLYFIN, title = "Binge", playlistType = "video", serverId = serverId)
        val movies = listOf(
            MediaItem(id = "p1", backend = BackendKind.JELLYFIN, kind = MediaKind.MOVIE, title = "First", serverId = serverId),
            MediaItem(id = "p2", backend = BackendKind.JELLYFIN, kind = MediaKind.MOVIE, title = "Second", serverId = serverId),
        )
        val server = stubBackend(serverId) { name, _ ->
            when (name) {
                "fetchPlaylistMetadata" -> playlistMeta
                "fetchPlaylistPage" -> LibraryPage(movies, totalCount = movies.size)
                else -> null
            }
        }
        val playback = PlaybackStateStore()
        val played = mutableListOf<MediaItem>()
        val queueLauncher = launcher(server, playback, played, playlistItems = movies)
        val store = PlaylistDetailStore(
            client = server,
            playlistId = "pl-1",
            cardOptions = { CardOptions() },
            play = { _, _, _ -> error("regular play not expected") },
            delete = { _, _ -> },
            openMenu = {},
            back = {},
            message = { _, _ -> },
            parentScope = scope,
            smartShuffle = { queueLauncher.launchSmartShuffledPlaylist(it) },
        )

        setContent {
            CompositionLocalProvider(LocalLayoutProbe provides probe) {
                TvFrame { PlaylistPage(store, onBack = {}) }
            }
        }
        waitForIdle()

        assertEquals("playlist.play", probe.focused)
        press(Key.DirectionRight)
        assertEquals("playlist.shuffle", probe.focused)
        press(Key.DirectionRight)
        assertEquals("playlist.smartShuffle", probe.focused)
        press(Key.DirectionCenter)

        assertTrue(playback.isQueueActive)
        assertTrue(playback.isShuffleActive)
        assertEquals("pl-1", playback.shuffleContextKey)
        assertEquals(setOf("p1", "p2"), playback.loadedItems.map { it.id }.toSet())
        assertEquals(playback.loadedItems.first().id, played.single().id)
    }

    private fun ComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }
}
