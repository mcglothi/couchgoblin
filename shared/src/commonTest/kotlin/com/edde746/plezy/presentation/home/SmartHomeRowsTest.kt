@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package com.edde746.plezy.presentation.home

import com.edde746.plezy.backend.FakeMediaBackend
import com.edde746.plezy.model.*
import com.edde746.plezy.presentation.browse.CardOptions
import com.edde746.plezy.presentation.browse.toHubUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

/** Fork: script every server call; no tests connect to a real media server. */
class SmartHomeRowsTest {
    private fun item(id: String, watched: Boolean = false, library: String? = "movies", time: Long? = null) = MediaItem(
        id, BackendKind.PLEX, MediaKind.MOVIE, title = id, serverId = "s", libraryId = library,
        viewCount = if (watched) 1 else 0, lastViewedAt = time,
    )
    private val library = MediaLibrary("movies", BackendKind.PLEX, "Movies", MediaKind.MOVIE, serverId = "s")
    private fun settled(onDeck: List<MediaItem> = listOf(item("seed", time = 100))) = DiscoverState(
        onDeck = onDeck, onDeckLoad = DiscoverLoad.LOADED, hubsLoad = DiscoverLoad.LOADED,
    )

    private class Server : FakeMediaBackend("s") {
        var relatedCalls = 0
        var related: suspend (String) -> List<MediaItem> = { emptyList() }
        var query: suspend (LibraryQuery) -> List<MediaItem> = { emptyList() }
        var collections: List<MediaItem> = emptyList()
        var members: suspend (String, Int?) -> List<MediaItem> = { _, _ -> emptyList() }
        var sorts = listOf(MediaSort("audienceRating", "Audience"))
        override suspend fun fetchRelatedHubs(id: String, count: Int): List<MediaHub> {
            relatedCalls++
            return listOf(MediaHub("related", "Related", "movie", related(id)))
        }
        override suspend fun fetchLibraryPagedContent(libraryId: String, query: LibraryQuery, libraryKind: MediaKind?) = LibraryPage(this.query(query), 1)
        override suspend fun fetchSortOptions(libraryId: String, libraryType: String?) = sorts
        override suspend fun stampLibrary(item: MediaItem) = if (item.id == "unstamped") item.copy(libraryId = "movies") else item
        override suspend fun fetchCollectionsPage(libraryId: String, start: Int?, size: Int?) = LibraryPage(collections, collections.size)
        override suspend fun fetchCollectionPage(collectionId: String, start: Int?, size: Int?, libraryId: String?, libraryTitle: String?): LibraryPage<MediaItem> {
            val items = members(collectionId, start)
            return LibraryPage(items, items.size)
        }
    }
    private fun TestScope.rows(server: Server, data: StateFlow<DiscoverState>, options: StateFlow<SmartHomeOptions> = MutableStateFlow(SmartHomeOptions()), libraries: StateFlow<List<MediaLibrary>> = MutableStateFlow(listOf(library)), changes: Flow<Unit> = emptyFlow()) =
        SmartHomeRows(data, options, libraries, changes, { mapOf(server.serverId to server) }, backgroundScope)

    @Test fun syntheticRowsResolveArtworkPerServerAndKeepCardSettings() {
        val clients = listOf(FakeMediaBackend("s"), FakeMediaBackend("other")).associateBy { it.serverId.value }
        val items = listOf(item("one", true).copy(thumbPath = "/poster"), item("two", true).copy(serverId = "other", thumbPath = "/poster"))
        val hub = MediaHub("smart", "Smart row", "movie", items)
        val ui = hub.toHubUi(null, CardOptions(showWatchedIndicators = false), clientOf = { clients[it.serverId] })
        assertEquals(listOf("s:/poster", "other:/poster"), ui.items.map { it.artwork?.key })
        assertTrue(ui.items.none { it.watched })
        assertFalse(ui.more)
    }

    @Test fun waitsForBothNativeRowsAndNeverBlocksTheirState() = runTest {
        val server = Server()
        val gate = CompletableDeferred<Unit>()
        server.related = { gate.await(); listOf(item("related")) }
        val data = MutableStateFlow(DiscoverState())
        val rows = rows(server, data)
        runCurrent()
        assertEquals(0, server.relatedCalls)
        data.value = settled().copy(hubsLoad = DiscoverLoad.LOADING)
        runCurrent()
        assertEquals(0, server.relatedCalls)
        data.value = settled()
        runCurrent()
        assertEquals(1, server.relatedCalls)
        assertEquals(DiscoverLoad.LOADED, data.value.hubsLoad)
        assertTrue(rows.rows.value.isEmpty())
        gate.complete(Unit)
        runCurrent()
        assertEquals("Because you watched seed", rows.rows.value.single().title)
    }

    @Test fun progressDoesNotRestartAnInFlightRelatedRequest() = runTest {
        val server = Server()
        val gate = CompletableDeferred<Unit>()
        server.related = { gate.await(); listOf(item("related")) }
        val data = MutableStateFlow(settled())
        val rows = rows(server, data)
        runCurrent()
        repeat(5) { offset ->
            data.value = settled(listOf(item("seed", time = 100).copy(viewOffsetMs = offset.toLong())))
            runCurrent()
        }
        assertEquals(1, server.relatedCalls)
        gate.complete(Unit)
        runCurrent()
        assertEquals("related", rows.rows.value.single().items.single().id)
    }

    @Test fun disabledRowsMakeNoCallsAndTogglingReusesSessionCache() = runTest {
        val server = Server().apply { related = { listOf(item("related")) } }
        val options = MutableStateFlow(SmartHomeOptions(false))
        val rows = rows(server, MutableStateFlow(settled()), options)
        runCurrent()
        assertEquals(0, server.relatedCalls)
        options.value = SmartHomeOptions()
        runCurrent()
        assertEquals(1, server.relatedCalls)
        options.value = SmartHomeOptions(false)
        runCurrent()
        assertTrue(rows.rows.value.isEmpty())
        options.value = SmartHomeOptions()
        runCurrent()
        assertEquals(1, server.relatedCalls)
        assertEquals("related", rows.rows.value.single().items.single().id)
    }

    @Test fun verifiesMembershipDropsWatchedAndHiddenAndCapsDistinctResults() = runTest {
        val server = Server().apply { related = {
            listOf(item("seen", true), item("hidden", library = "hidden"), item("catalog", library = null), item("unstamped", library = null)) +
                (0..30).flatMap { listOf(item("movie$it"), item("movie$it")) }
        } }
        val rows = rows(server, MutableStateFlow(settled()))
        runCurrent()
        val items = rows.rows.value.single().items
        assertEquals(20, items.size)
        assertEquals(20, items.distinctBy { it.globalKey }.size)
        assertEquals("unstamped", items.first().id)
        assertTrue(items.none { it.id in setOf("seen", "hidden", "catalog") })
    }

    @Test fun hidingALibraryAndChangingCredentialsInvalidateCachedResults() = runTest {
        val server = Server().apply { related = { listOf(item("related")) } }
        val libraries = MutableStateFlow(listOf(library))
        val changes = MutableSharedFlow<Unit>()
        val rows = rows(server, MutableStateFlow(settled()), libraries = libraries, changes = changes)
        runCurrent()
        assertEquals(1, server.relatedCalls)
        libraries.value = emptyList()
        runCurrent()
        assertTrue(rows.rows.value.isEmpty())
        libraries.value = listOf(library)
        runCurrent()
        assertEquals(2, server.relatedCalls)
        data class Session(val profile: String)
        server.authenticationSessionId = Session("same value")
        changes.emit(Unit)
        runCurrent()
        assertEquals(3, server.relatedCalls)
        server.authenticationSessionId = Session("same value")
        changes.emit(Unit)
        runCurrent()
        assertEquals(4, server.relatedCalls)
    }

    @Test fun topRatedUsesServerSideUnwatchedRatingSortAndNoHistory() = runTest {
        val server = Server()
        val queries = mutableListOf<LibraryQuery>()
        server.query = { query -> queries += query; listOf(item("best").copy(rating = 9.0), item("seen", true)) }
        val rows = rows(server, MutableStateFlow(settled()), MutableStateFlow(SmartHomeOptions(false, true)))
        runCurrent()
        assertEquals(LibrarySort("audienceRating"), queries.single().sort)
        assertEquals(listOf(LibraryFilter("unwatched", listOf("1"))), queries.single().filters)
        assertEquals(20, queries.single().limit)
        assertEquals(listOf("best"), rows.rows.value.single().items.map { it.id })
        assertEquals(0, server.relatedCalls)
    }

    @Test fun mostRecentFinishedTitleUsesActorOrDirectorAndRemovesSeed() = runTest {
        val server = Server()
        server.query = { query ->
            assertEquals(LibrarySort("lastViewedAt"), query.sort)
            assertEquals(LibraryFilterOperator.IS_NOT, query.filters.single().op)
            listOf(item("finished", true, time = 200))
        }
        server.items = { item("finished", true).copy(raw = Json.parseToJsonElement("""{"Director":[{"id":7,"tag":"Director Name"}]}""").jsonObject) }
        server.personMediaPage = { id, _, size ->
            assertEquals("7", id); assertEquals(40, size)
            LibraryPage(listOf(item("finished", true), item("other", true)), 2)
        }
        val rows = rows(server, MutableStateFlow(settled()), MutableStateFlow(SmartHomeOptions(false, moreFromPerson = true)))
        runCurrent()
        assertEquals("More from Director Name", rows.rows.value.single().title)
        assertEquals(listOf("other"), rows.rows.value.single().items.map { it.id })
    }

    @Test fun collectionRowRequiresBothWatchStatesAndDoesNotDuplicateTitles() = runTest {
        val server = Server()
        server.collections = listOf(item("new"), item("complete"), item("partial"), item("partial2"))
        server.members = { id, _ -> when (id) {
            "new" -> listOf(item("notStarted"))
            "complete" -> listOf(item("seen", true))
            else -> listOf(item("seen", true), item("remaining"))
        } }
        val rows = rows(server, MutableStateFlow(settled()), MutableStateFlow(SmartHomeOptions(false, finishCollection = true)))
        runCurrent()
        assertEquals(listOf("remaining"), rows.rows.value.single().items.map { it.id })
    }

    @Test fun collectionRowsFetchOrderedWavesWithAtMostFourRequests() = runTest {
        val server = Server()
        server.collections = (0 until 10).map { item("collection$it") }
        var inFlight = 0
        var maxInFlight = 0
        server.members = { id, _ ->
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            try {
                kotlinx.coroutines.delay(1)
                listOf(item("watched$id", true), item("remaining$id"))
            } finally {
                inFlight--
            }
        }
        val rows = rows(server, MutableStateFlow(settled()), MutableStateFlow(SmartHomeOptions(false, finishCollection = true)))
        runCurrent()
        advanceTimeBy(100)
        runCurrent()
        assertTrue(maxInFlight > 1)
        assertTrue(maxInFlight <= 4)
        assertEquals((0 until 10).map { "remainingcollection$it" }, rows.rows.value.single().items.map { it.id })
    }

    @Test fun slowRelatedRequestTimesOutWithoutPreventingOtherRows() = runTest {
        val server = Server().apply {
            related = { CompletableDeferred<Unit>().await(); emptyList() }
            query = { listOf(item("rated")) }
        }
        val rows = rows(server, MutableStateFlow(settled()), MutableStateFlow(SmartHomeOptions(topRated = true)))
        runCurrent()
        advanceTimeBy(15_001)
        runCurrent()
        assertEquals(listOf("rated"), rows.rows.value.single().items.map { it.id })
    }
}
