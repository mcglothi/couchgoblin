@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.edde746.plezy.presentation.home

import com.edde746.plezy.backend.FakeMediaBackend
import com.edde746.plezy.catalog.CatalogItem
import com.edde746.plezy.catalog.CatalogItemIds
import com.edde746.plezy.catalog.CatalogSourceId
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaHub
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.model.MediaLibrary
import com.edde746.plezy.model.ServerId
import com.edde746.plezy.model.SpecialsOrdering
import com.edde746.plezy.plex.tv.PlexFriendAction
import com.edde746.plezy.plex.tv.PlexFriendActivity
import com.edde746.plezy.presentation.browse.CardOptions
import com.edde746.plezy.presentation.browse.MediaActions
import com.edde746.plezy.presentation.browse.MediaMenu
import com.edde746.plezy.presentation.navigation.PlezyNavigator
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.servers.DataAggregationService
import com.edde746.plezy.servers.DeletionNotifier
import com.edde746.plezy.servers.FakeLibraryPreferences
import com.edde746.plezy.servers.FakeOfflineWatchDownloads
import com.edde746.plezy.servers.FakeOnlineServers
import com.edde746.plezy.servers.FakeWatchClients
import com.edde746.plezy.servers.HiddenLibrariesStore
import com.edde746.plezy.servers.InMemoryOfflineWatchQueue
import com.edde746.plezy.servers.LibraryContentNotifier
import com.edde746.plezy.servers.LibraryRefreshNotifier
import com.edde746.plezy.servers.OfflineWatchProvider
import com.edde746.plezy.servers.OfflineWatchSyncService
import com.edde746.plezy.servers.RecordingTrackers
import com.edde746.plezy.servers.RemovalNotifier
import com.edde746.plezy.servers.ToggleOfflineMode
import com.edde746.plezy.servers.WatchActions
import com.edde746.plezy.servers.WatchStateNotifier
import com.edde746.plezy.servers.WatchedThresholdSource
import com.edde746.plezy.settings.ContinueWatchingAction
import com.edde746.plezy.settings.EpisodeAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration

/** Fork: Friends' activity Home row formatting, visibility, and library-vs-Discover selection. */
class FriendsActivityHomeTest {
    private val inLibraryCatalog = CatalogItem(
        source = CatalogSourceId.PLEX,
        kind = MediaKind.MOVIE,
        title = "Dune: Part Two",
        ids = CatalogItemIds(plex = "5d7768ba9ab544002150885a"),
        year = 2024,
        posterUrl = "https://metadata-static.plex.tv/dune-poster.jpg",
    )

    private val discoverOnlyCatalog = CatalogItem(
        source = CatalogSourceId.PLEX,
        kind = MediaKind.SHOW,
        title = "Severance",
        ids = CatalogItemIds(plex = "5e162999d04a1b0041908c11"),
        year = 2022,
        posterUrl = "https://metadata-static.plex.tv/severance-poster.jpg",
    )

    private val localMovie = MediaItem(
        id = "42",
        backend = BackendKind.PLEX,
        kind = MediaKind.MOVIE,
        title = "Dune: Part Two",
        serverId = "server_1",
        guid = "plex://movie/5d7768ba9ab544002150885a",
    )

    @Test
    fun hidesRowWhenEmptyAndShowsFriendAttributionCardsWhenPresent() = runTest {
        val friends = MutableStateFlow<List<PlexFriendActivity>>(emptyList())
        val (home, _) = buildHome(friends)
        runCurrent()

        assertNull(home.state.value.hubs.firstOrNull { it.id == HomeStore.FRIENDS_ACTIVITY_ID })

        friends.value = listOf(
            PlexFriendActivity(
                friendName = "Alice",
                item = inLibraryCatalog.toMediaItem().copy(guid = "plex://movie/5d7768ba9ab544002150885a"),
                friendAvatarUrl = "https://plex.tv/users/alice/avatar",
                action = PlexFriendAction.Watched,
            ),
            PlexFriendActivity(
                friendName = "Bob",
                item = discoverOnlyCatalog.toMediaItem().copy(guid = "plex://show/5e162999d04a1b0041908c11"),
                friendAvatarUrl = "https://plex.tv/users/bob/avatar",
                action = PlexFriendAction.Rated(4.5),
            ),
        )
        runCurrent()

        val row = assertNotNull(home.state.value.hubs.firstOrNull { it.id == HomeStore.FRIENDS_ACTIVITY_ID })
        assertEquals(2, row.items.size)
        val first = row.items[0]
        assertEquals("Dune: Part Two", first.title)
        assertEquals("Alice · watched", first.caption)
        assertEquals("Alice", first.attribution?.name)
        assertEquals("watched", first.attribution?.action)
        assertNotNull(first.attribution?.avatar)
        assertNotNull(first.artwork)

        val second = row.items[1]
        assertEquals("Severance", second.title)
        assertEquals("Bob · rated 4.5★", second.caption)
        assertEquals("Bob", second.attribution?.name)
        assertEquals("rated 4.5★", second.attribution?.action)
    }

    @Test
    fun selectingCardOpensLibraryItemWhenMatchedByGuidOtherwiseDiscoverDetail() = runTest {
        val friends = MutableStateFlow(
            listOf(
                PlexFriendActivity(
                    friendName = "Alice",
                    item = inLibraryCatalog.toMediaItem().copy(guid = "plex://movie/5d7768ba9ab544002150885a"),
                    action = PlexFriendAction.Watched,
                ),
                PlexFriendActivity(
                    friendName = "Bob",
                    item = discoverOnlyCatalog.toMediaItem().copy(guid = "plex://show/5e162999d04a1b0041908c11"),
                    action = PlexFriendAction.Rated(4.0),
                ),
            ),
        )
        val queried = mutableListOf<String?>()
        val (home, navigator) = buildHome(friends) { catalog ->
            queried += catalog.ids.plex
            if (catalog.ids.plex == inLibraryCatalog.ids.plex) localMovie else null
        }
        runCurrent()

        val row = assertNotNull(home.state.value.hubs.firstOrNull { it.id == HomeStore.FRIENDS_ACTIVITY_ID })

        // Owned movie opens the user's own library detail.
        home.open(HomeStore.FRIENDS_ACTIVITY_ID, row.items[0].id)
        runCurrent()
        val libraryRoute = assertIs<Route.MediaDetail>(navigator.current)
        assertEquals(ServerId("server_1"), libraryRoute.serverId)
        assertEquals("42", libraryRoute.itemId)

        // Unowned show falls back to its Discover catalog detail.
        home.open(HomeStore.FRIENDS_ACTIVITY_ID, row.items[1].id)
        runCurrent()
        val discoverRoute = assertIs<Route.CatalogDetail>(navigator.current)
        assertEquals(discoverOnlyCatalog.ids.plex, discoverRoute.item.ids.plex)
        assertEquals("Severance", discoverRoute.item.title)

        assertEquals(listOf(inLibraryCatalog.ids.plex, discoverOnlyCatalog.ids.plex), queried)
    }

    @Test
    fun selectingCardFallsBackToDiscoverWhenLibraryLookupFails() = runTest {
        val friends = MutableStateFlow(
            listOf(
                PlexFriendActivity(
                    friendName = "Bob",
                    item = discoverOnlyCatalog.toMediaItem(),
                    action = PlexFriendAction.Rated(5.0),
                ),
            ),
        )
        val (home, navigator) = buildHome(friends) { error("server timeout") }
        runCurrent()

        val row = assertNotNull(home.state.value.hubs.firstOrNull { it.id == HomeStore.FRIENDS_ACTIVITY_ID })
        home.open(HomeStore.FRIENDS_ACTIVITY_ID, row.items.single().id)
        runCurrent()

        val discoverRoute = assertIs<Route.CatalogDetail>(navigator.current)
        assertEquals(discoverOnlyCatalog.ids.plex, discoverRoute.item.ids.plex)
    }

    private fun TestScope.buildHome(
        friends: MutableStateFlow<List<PlexFriendActivity>>,
        resolveLibrary: suspend (CatalogItem) -> MediaItem? = { null },
    ): Pair<HomeStore, PlezyNavigator> {
        val backend = object : FakeMediaBackend("server_1") {
            override suspend fun fetchGlobalHubs(limit: Int, includePlaybackHubs: Boolean, diagnostics: com.edde746.plezy.backend.HubFetchDiagnostics?): List<MediaHub> =
                listOf(MediaHub("recent", "Recently Added", "movie", listOf(localMovie), serverId = "server_1"))
        }
        val servers = FakeOnlineServers().apply { register(backend) }
        val hidden = HiddenLibrariesStore(FakeLibraryPreferences(), scope = backgroundScope)
        val aggregation = DataAggregationService(servers) { emptyMap() }
        val watchStates = WatchStateNotifier()
        val deletions = DeletionNotifier()
        val removals = RemovalNotifier()
        val discover = DiscoverStore(
            servers = servers,
            aggregation = aggregation,
            hiddenLibraries = hidden,
            libraries = MutableStateFlow(emptyList<MediaLibrary>()),
            onlineServerChanges = emptyFlow(),
            watchStates = watchStates,
            deletions = deletions,
            libraryContent = LibraryContentNotifier(),
            profileId = "p1",
            isProfileBinding = { false },
            useGlobalHubs = { true },
            isRefreshBlocked = { false },
            parentScope = backgroundScope,
            timeSource = testScheduler.timeSource,
        )
        discover.load()
        val navigator = PlezyNavigator(Route.Home)
        val offlineMode = ToggleOfflineMode()
        val clients = FakeWatchClients()
        val trackers = RecordingTrackers()
        val sync = OfflineWatchSyncService(
            InMemoryOfflineWatchQueue(), FakeOfflineWatchDownloads(), clients, watchStates, trackers,
            thresholds = object : WatchedThresholdSource {
                override fun reportsServerThreshold(client: com.edde746.plezy.backend.MediaBackend): Boolean = false
                override fun cachedPercent(serverId: ServerId): Int? = null
            },
            offlineMode = offlineMode,
            scope = backgroundScope,
            minSyncInterval = Duration.ZERO,
            forceSyncOnResume = false,
            timeSource = testScheduler.timeSource,
        )
        val offlineWatch = OfflineWatchProvider(sync, FakeOfflineWatchDownloads(), watchStates, backgroundScope, { SpecialsOrdering.SPECIALS_LAST }, { false })
        val menu = MediaMenu(
            navigator = navigator,
            client = clients::client,
            isOnline = { false },
            isOwnerOrAdmin = { false },
            activeProfile = { null },
            hasMultipleProfiles = { false },
            isOffline = { false },
            fresh = { it },
            watchStateChanges = emptyFlow(),
            watchActions = WatchActions(clients, offlineMode, offlineWatch, watchStates, trackers, backgroundScope),
            deletions = deletions,
            libraryRefresh = LibraryRefreshNotifier(),
            removals = removals,
            addedToList = { _, _ -> },
            play = {},
            launchQueue = { throw AssertionError("no queue launch expected") },
            scope = backgroundScope,
            continueWatchingCopiesOf = discover::continueWatchingCopiesOf,
        )
        val actions = MediaActions(
            navigator,
            MutableStateFlow(ContinueWatchingAction.PLAY),
            MutableStateFlow(EpisodeAction.PLAY),
            copiesOf = { emptyList() },
            play = {},
            playTrack = {},
            openLibrary = {},
            notify = {},
            menu = menu,
        )
        val home = HomeStore(
            MutableStateFlow(discover),
            { null },
            MutableStateFlow(CardOptions()),
            MutableStateFlow(false),
            watchState = null,
            actions = actions,
            navigator = navigator,
            libraryRow = MutableStateFlow(LibraryRow(emptyList(), settled = true)),
            selectLibrary = {},
            scope = backgroundScope,
            friendsActivity = friends,
            resolveFriendLibraryItem = resolveLibrary,
        )
        return home to navigator
    }
}
