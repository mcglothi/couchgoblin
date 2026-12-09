package com.edde746.plezy.presentation.theme.base16

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.net.readBody
import com.edde746.plezy.settings.AppSettings
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readBuffer
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Fork: Offline-first gallery. A conditional GitHub tree request discovers extras at most daily; complete refreshes
 * replace one atomic JSON cache. Installed schemes remain available even when removed from the upstream tree.
 */
class Base16Gallery internal constructor(
    private val http: HttpClient,
    directory: String,
    private val installed: StateFlow<List<Base16Scheme>>,
    scope: CoroutineScope,
    private val clock: Clock = Clock.System,
) {
    constructor(http: HttpClient, directory: String, settings: DeviceSettingsRepository, scope: CoroutineScope) :
        this(http, directory, installedFlow(settings, scope), scope)

    private val file = Path(directory, "base16-gallery.json")
    private val lock = Mutex()
    private var cache = Cache()
    private var loaded = false
    private val mutableCatalog = MutableStateFlow(merge(emptyList(), installed.value))
    val catalog: StateFlow<List<Base16Scheme>> = mutableCatalog.asStateFlow()
    private val mutableLastRefreshed = MutableStateFlow<Long?>(null)
    /** Fork: Epoch milliseconds of the last successful complete catalog check. */
    val lastRefreshed: StateFlow<Long?> = mutableLastRefreshed.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            lock.withLock { load() }
            installed.collect { lock.withLock { mutableCatalog.value = merge(cache.schemes, it) } }
        }
    }

    /** Fork: Returns false on failed, oversized, truncated or invalid responses; cancellation propagates. */
    suspend fun refresh(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            load()
            val now = clock.now().toEpochMilliseconds()
            if (!force && cache.lastCheck != null && now - cache.lastCheck!! in 0 until DAY) return@withLock cache.lastRefreshed == cache.lastCheck
            // Persist attempts too: repeated failures do not hammer GitHub after relaunch.
            cache = cache.copy(lastCheck = now)
            try {
                save(cache)
                withTimeoutOrNull(60.seconds) {
                    val answer = fetch(TREE_URL, 2 * 1024 * 1024 - 1, cache.etag)
                    val fresh = when (answer.status) {
                        304 -> {
                            check(cache.lastRefreshed != null)
                            cache.copy(lastRefreshed = now)
                        }
                        200 -> {
                            val tree = json.decodeFromString<Tree>(answer.body)
                            val ids = treeIds(tree)
                            val bundled = Base16Bundled.schemes.map { it.id }.toSet()
                            val permits = Semaphore(4)
                            val results = coroutineScope {
                                ids.filter { it !in bundled }.map { id -> async {
                                    permits.withPermit {
                                        try {
                                            val yaml = fetch("https://raw.githubusercontent.com/tinted-theming/schemes/${tree.sha}/base16/$id.yaml", Base16Parser.MAX_BYTES)
                                            check(yaml.status == 200)
                                            Base16Parser.parse(yaml.body, id) to true
                                        } catch (e: CancellationException) { throw e }
                                        catch (_: Exception) { cache.schemes.find { it.id == id } to false }
                                    }
                                } }.awaitAll()
                            }
                            // Retry incomplete trees next time rather than retaining their ETag.
                            val complete = results.all { it.second }
                            Cache(answer.etag.takeIf { complete }, now, if (complete) now else cache.lastRefreshed, results.mapNotNull { it.first })
                        }
                        else -> error("HTTP ${answer.status}")
                    }
                    save(fresh)
                    cache = fresh
                    publish()
                    fresh.lastRefreshed == now
                } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        try {
            if (SystemFileSystem.exists(file)) {
                require((SystemFileSystem.metadataOrNull(file)?.size ?: Long.MAX_VALUE) <= CACHE_LIMIT)
                val bytes = SystemFileSystem.source(file).buffered().use { it.readByteArray() }
                require(bytes.size <= CACHE_LIMIT)
                cache = json.decodeFromString<Cache>(bytes.decodeToString())
            }
        } catch (_: Exception) { cache = Cache() }
        publish()
    }

    private fun publish() {
        mutableCatalog.value = merge(cache.schemes, installed.value)
        mutableLastRefreshed.value = cache.lastRefreshed
    }

    private fun save(value: Cache) {
        SystemFileSystem.createDirectories(file.parent!!)
        val bytes = json.encodeToString(value).encodeToByteArray()
        require(bytes.size <= CACHE_LIMIT)
        val part = Path(file.toString() + ".part")
        SystemFileSystem.sink(part).buffered().use { it.write(bytes) }
        SystemFileSystem.atomicMove(part, file)
    }

    private data class Answer(val status: Int, val body: String, val etag: String? = null)

    private suspend fun fetch(url: String, limit: Int, etag: String? = null): Answer =
        http.prepareGet(url) { if (etag != null) header(HttpHeaders.IfNoneMatch, etag) }.execute { response ->
            val bytes = if (response.status.value == 200) response.readBody { it.readBuffer(limit.toLong() + 1) }.readByteArray() else byteArrayOf()
            require(bytes.size <= limit)
            Answer(response.status.value, bytes.decodeToString(throwOnInvalidSequence = true), response.headers[HttpHeaders.ETag])
        }

    @Serializable
    private data class Cache(val etag: String? = null, val lastCheck: Long? = null, val lastRefreshed: Long? = null, val schemes: List<Base16Scheme> = emptyList())

    @Serializable
    internal data class Tree(val sha: String, val truncated: Boolean, val tree: List<Entry>)

    @Serializable
    internal data class Entry(val path: String, val type: String)

    companion object {
        internal const val TREE_URL = "https://api.github.com/repos/tinted-theming/schemes/git/trees/spec-0.11?recursive=1"
        private const val DAY = 24 * 60 * 60 * 1000L
        private const val CACHE_LIMIT = 8 * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true }

        private fun installedFlow(settings: DeviceSettingsRepository, scope: CoroutineScope): StateFlow<List<Base16Scheme>> {
            val flow = MutableStateFlow<List<Base16Scheme>>(emptyList())
            scope.launch { settings.observe(AppSettings.base16Installed).collect { flow.value = it } }
            return flow.asStateFlow()
        }

        internal fun treeIds(tree: Tree): List<String> {
            require(!tree.truncated && tree.sha.matches(Regex("[a-f0-9]{40}")))
            return tree.tree.filter { it.type == "blob" && it.path.matches(Regex("base16/[a-z0-9][a-z0-9-]*\\.yaml")) }
                .map { it.path.removePrefix("base16/").removeSuffix(".yaml") }.distinct().sorted()
        }

        internal fun merge(extras: List<Base16Scheme>, installed: List<Base16Scheme>): List<Base16Scheme> {
            val featured = Base16Defaults.featuredIds
            return (Base16Bundled.schemes + extras + installed).distinctBy { it.id }
                .sortedWith(compareBy<Base16Scheme> { featured.indexOf(it.id).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
                    .thenBy { it.name.lowercase() }.thenBy { it.id })
        }
    }
}
