package com.edde746.plezy.presentation.home

import com.edde746.plezy.backend.MediaBackend
import com.edde746.plezy.log.Log
import com.edde746.plezy.model.*
import com.edde746.plezy.strings.T
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/** Fork: optional library-only recommendations, fetched after Home's native shelves, cached for this profile session. */
data class SmartHomeOptions(
    val becauseYouWatched: Boolean = true,
    val topRated: Boolean = false,
    val moreFromPerson: Boolean = false,
    val finishCollection: Boolean = false,
) {
    internal fun enabled() = listOfNotNull(
        SmartRow.BECAUSE.takeIf { becauseYouWatched }, SmartRow.TOP_RATED.takeIf { topRated },
        SmartRow.PERSON.takeIf { moreFromPerson }, SmartRow.COLLECTION.takeIf { finishCollection },
    )
}

internal enum class SmartRow { BECAUSE, TOP_RATED, PERSON, COLLECTION }

/** Fork: no disk cache, catalog scans or work on the initial Home loading path; cancellation follows the profile. */
class SmartHomeRows(
    discover: StateFlow<DiscoverState>,
    options: Flow<SmartHomeOptions>,
    libraries: Flow<List<MediaLibrary>>,
    serverChanges: Flow<Unit>,
    clients: () -> Map<ServerId, MediaBackend>,
    scope: CoroutineScope,
) {
    private val mutableRows = MutableStateFlow<List<MediaHub>>(emptyList())
    val rows: StateFlow<List<MediaHub>> = mutableRows.asStateFlow()
    private val cache = mutableMapOf<SmartRow, List<MediaHub>>()
    private var namespace: Namespace? = null

    init {
        scope.launch {
            combine(discover, options, libraries, serverChanges.onStart { emit(Unit) }) { data, selected, visible, _ ->
                Context(data, selected, visible.filter { !it.hidden && it.kind in VIDEO_LIBRARIES }, clients().values.filterNot { it.isOfflineMode })
            }.distinctUntilChanged { old, new ->
                // Progress updates must not cancel/restart optional HTTP requests. The seed stays fixed this session.
                old.namespace == new.namespace && old.options == new.options &&
                    old.data.isLoading == new.data.isLoading && old.data.areHubsLoading == new.data.areHubsLoading
            }.collectLatest { context ->
                if (namespace != context.namespace) { namespace = context.namespace; cache.clear(); mutableRows.value = emptyList() }
                val enabled = context.options.enabled()
                fun publish() { mutableRows.value = enabled.flatMap { cache[it].orEmpty() } }
                publish()
                if (context.data.isLoading || context.data.areHubsLoading) return@collectLatest
                val loader = Loader(context)
                for (row in enabled) {
                    if (row !in cache) {
                        // Each leg is bounded and failure-isolated: optional shelves can never break built-in Home.
                        cache[row] = withTimeoutOrNull(15_000) { safe { loader.load(row) } }.orEmpty()
                        publish()
                    }
                }
            }
        }
    }

    // Authentication sessions are compared by identity, even if their value types implement equality.
    private class SessionKey(val server: String, val session: Any) {
        override fun equals(other: Any?) = other is SessionKey && server == other.server && session === other.session
        override fun hashCode() = server.hashCode()
    }
    private data class Namespace(val sessions: List<SessionKey>, val libraries: List<String>)
    private data class Context(val data: DiscoverState, val options: SmartHomeOptions, val libraries: List<MediaLibrary>, val clients: List<MediaBackend>) {
        val namespace = Namespace(clients.map { SessionKey(it.cacheServerId, it.authenticationSessionId) }, libraries.map { it.globalKey }.sorted())
    }

    private class Loader(private val context: Context) {
        private val libraries = context.libraries
        private fun client(library: MediaLibrary) = context.clients.firstOrNull { it.serverId.value == library.serverId && !it.isOfflineMode }
        private fun client(item: MediaItem) = context.clients.firstOrNull { it.serverId.value == item.serverId && !it.isOfflineMode }
        private var history: MediaItem? = null
        private var historyLoaded = false

        private suspend fun recentFinished(): MediaItem? {
            if (historyLoaded) return history
            historyLoaded = true
            val candidates = libraries.mapNotNull { library ->
                val backend = client(library) ?: return@mapNotNull null
                safe {
                    backend.fetchLibraryPagedContent(library.id, LibraryQuery(
                        kind = if (library.kind == MediaKind.SHOW) MediaKind.EPISODE else MediaKind.MOVIE,
                        limit = 1, sort = LibrarySort("lastViewedAt"),
                        filters = listOf(LibraryFilter(MediaFilterField.UNWATCHED, listOf("1"), LibraryFilterOperator.IS_NOT)),
                    ), library.kind).items.firstOrNull { it.isWatched && (it.lastViewedAt ?: 0) > 0 }
                        ?.copy(libraryId = library.id, libraryTitle = library.title)
                }
            }
            history = candidates.maxByOrNull { it.lastViewedAt ?: 0 }
            return history
        }

        /** Similar/person APIs may return off-library Plex catalog hits or unstamped Jellyfin rows: verify membership. */
        private suspend fun libraryItems(items: List<MediaItem>, unwatched: Boolean = true): List<MediaItem> {
            val found = mutableListOf<MediaItem>()
            for (item in items.distinctBy { it.globalKey }.take(60)) {
                if (item.kind !in VIDEO_TITLES || (unwatched && item.isWatched)) continue
                val backend = client(item) ?: continue
                val stamped = if (item.libraryId != null) item else safe { backend.stampLibrary(item) } ?: continue
                if (libraries.none { it.serverId == stamped.serverId && it.id == stamped.libraryId }) continue
                found += stamped
                if (found.size == LIMIT) break
            }
            return found
        }

        private fun hub(row: SmartRow, title: String, items: List<MediaItem>): List<MediaHub> =
            if (items.isEmpty()) emptyList() else listOf(MediaHub(
                id = "couchgoblin_${row.name.lowercase()}", title = title, type = "mixed", items = items.take(LIMIT),
                identifier = "couchgoblin", size = minOf(items.size, LIMIT), more = false,
            ))

        suspend fun load(row: SmartRow): List<MediaHub> = when (row) {
            SmartRow.BECAUSE -> {
                val seed = context.data.onDeck.filter { it.libraryGlobalKey in libraries.map { library -> library.globalKey } && (it.lastViewedAt ?: 0) > 0 }
                    .maxByOrNull { it.lastViewedAt ?: 0 } ?: recentFinished()
                val backend = seed?.let(::client)
                if (seed == null || backend == null) emptyList() else {
                    val id = if (seed.kind == MediaKind.EPISODE) seed.grandparentId ?: seed.id else seed.id
                    val title = if (seed.kind == MediaKind.EPISODE) seed.grandparentTitle ?: seed.displayTitle else seed.displayTitle
                    val related = backend.fetchRelatedHubs(id, LIMIT * 2).flatMap { it.items }.filter { it.id != id }
                    hub(row, T.smartHome.becauseYouWatched(title), libraryItems(related))
                }
            }
            SmartRow.TOP_RATED -> {
                val items = libraries.flatMap { library ->
                    val backend = client(library) ?: return@flatMap emptyList()
                    safe {
                        val sorts = backend.fetchSortOptions(library.id, library.kind.id)
                        val sort = listOf("audienceRating", "rating", "criticRating").firstNotNullOfOrNull { key -> sorts.firstOrNull { it.key == key } } ?: return@safe emptyList()
                        backend.fetchLibraryPagedContent(library.id, LibraryQuery(
                            kind = library.kind, limit = LIMIT, sort = LibrarySort(sort.key),
                            filters = listOf(LibraryFilter(MediaFilterField.UNWATCHED, listOf("1"))),
                        ), library.kind).items.map { it.copy(libraryId = library.id, libraryTitle = library.title) }
                    }.orEmpty()
                }
                hub(row, T.smartHome.topRated, libraryItems(items.sortedByDescending { item ->
                    item.raw?.get("audienceRating")?.toString()?.trim('"')?.toDoubleOrNull() ?: item.rating ?: 0.0
                }))
            }
            SmartRow.PERSON -> {
                val seed = recentFinished()
                val backend = seed?.let(::client)
                val detail = if (seed != null && backend != null) backend.fetchItem(seed.id) else null
                val person = detail?.roles?.firstOrNull { !it.id.isNullOrBlank() } ?: detail?.let { item ->
                    val credits = item.raw?.get(if (item.backend == BackendKind.PLEX) "Director" else "People") as? JsonArray
                    credits?.filterIsInstance<JsonObject>()?.firstNotNullOfOrNull { credit ->
                        fun value(key: String) = (credit[key] as? JsonPrimitive)?.contentOrNull
                        if (item.backend != BackendKind.PLEX && value("Type") != "Director") null else {
                            val id = value(if (item.backend == BackendKind.PLEX) "id" else "Id")
                            val name = value(if (item.backend == BackendKind.PLEX) "tag" else "Name")
                            if (id.isNullOrBlank() || name.isNullOrBlank()) null else MediaRole(id, name)
                        }
                    }
                }
                if (person?.id == null || backend == null) emptyList() else {
                    val items = backend.fetchPersonMediaPage(person.id, 0, LIMIT * 2).items.filter { it.id != seed?.id }
                    hub(row, T.smartHome.moreFrom(person.tag), libraryItems(items, unwatched = false))
                }
            }
            SmartRow.COLLECTION -> {
                val remaining = mutableListOf<MediaItem>()
                val checkedCollections = mutableSetOf<String>()
                val requests = Semaphore(4)
                data class Collection(val library: MediaLibrary, val backend: MediaBackend, val item: MediaItem)
                val collections = coroutineScope {
                    libraries.map { library -> async {
                        val backend = client(library) ?: return@async emptyList()
                        requests.withPermit { safe { backend.fetchCollectionsPage(library.id, 0, 20).items }.orEmpty() }
                            .map { Collection(library, backend, it) }
                    } }.awaitAll().flatten()
                }.filter { checkedCollections.add(it.item.globalKey) }

                suspend fun members(collection: Collection): List<MediaItem> {
                    val members = mutableListOf<MediaItem>()
                    // Stop once both states are proven; huge box sets never trigger an unbounded drain.
                    for (page in 0 until 5) {
                        val part = requests.withPermit {
                            safe { collection.backend.fetchCollectionPage(collection.item.id, page * 100, 100, collection.library.id, collection.library.title) }
                        } ?: break
                        members += part.items.filter { it.kind in VIDEO_TITLES }
                        if (members.any { it.isWatched } && members.any { !it.isWatched }) break
                        if ((page + 1) * 100 >= part.totalCount || part.items.isEmpty()) break
                    }
                    return if (members.any { it.isWatched }) members.filter { !it.isWatched }.map {
                        // Plex collections belong to their section. MediaBrowser box sets are global;
                        // leave their members unstamped so libraryItems verifies actual visible ancestors.
                        if (collection.backend.backend == BackendKind.PLEX) it.copy(libraryId = collection.library.id, libraryTitle = collection.library.title) else it
                    } else emptyList()
                }

                for (wave in collections.chunked(4)) {
                    val found = coroutineScope { wave.map { collection -> async { members(collection) } }.awaitAll() }
                    found.forEach { remaining += it }
                    if (remaining.distinctBy { it.globalKey }.size >= LIMIT) break
                }
                hub(row, T.smartHome.finishCollection, libraryItems(remaining))
            }
        }
    }

    companion object {
        private const val LIMIT = 20
        private val VIDEO_LIBRARIES = setOf(MediaKind.MOVIE, MediaKind.SHOW)
        private val VIDEO_TITLES = setOf(MediaKind.MOVIE, MediaKind.SHOW, MediaKind.EPISODE)
        private suspend fun <T> safe(block: suspend () -> T): T? = try { block() } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SmartHome", e) { "Optional Home recommendation unavailable" }; null
        }
    }
}
