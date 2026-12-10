package com.edde746.plezy.presentation.arr

import com.edde746.plezy.arr.*
import com.edde746.plezy.servers.childScope
import com.edde746.plezy.strings.T
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/** Fork: each manager's results and errors are independent, including its queue and calendar endpoints. */
data class ArrServiceUi(
    val service: ArrService,
    val connected: Boolean = false,
    val queue: List<ArrQueueItem> = emptyList(),
    val calendar: List<ArrCalendarItem> = emptyList(),
    val error: String? = null,
)

/** Fork: a read-only admin overview; credentials never appear in observable state. */
data class ArrUiState(val services: List<ArrServiceUi> = ArrService.entries.map { ArrServiceUi(it) }, val loading: Boolean = true, val message: String? = null)

/** Fork: retains the profile's Arr overview and cancels all requests when its screen is released. */
class ArrStore(
    private val connections: ArrConnections,
    private val http: HttpClient,
    parent: CoroutineScope,
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: Clock = Clock.System,
    /** Fork: Sonarr and Radarr as the connected Seerr is set up with them; null without Seerr. */
    private val seerrImport: (suspend () -> Map<ArrService, ArrConnection>)? = null,
) {
    val canImportFromSeerr: Boolean get() = seerrImport != null

    private val scope = parent.childScope()
    private val mutable = MutableStateFlow(ArrUiState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private var writeJob: Job? = null
    init { refresh() }

    fun refresh() {
        if (job?.isActive == true || writeJob?.isActive == true) return
        mutable.value = mutable.value.copy(loading = true)
        job = scope.launch {
            val rows = coroutineScope { ArrService.entries.map { service -> async { load(service) } }.awaitAll() }
            mutable.value = mutable.value.copy(services = rows, loading = false)
        }
    }

    private suspend fun load(service: ArrService): ArrServiceUi {
        val connection = try { connections.get(service) } catch (e: CancellationException) { throw e } catch (_: Exception) {
            return ArrServiceUi(service, error = T.arr.storageFailed)
        } ?: return ArrServiceUi(service)
        val client = ArrClient(http, connection, service, parseDispatcher)
        // Fork: say why it failed: no answer at all (network or firewall), the key refused, or a sign-in page answered.
        fun reason(e: Exception, fallback: String): String {
            val text = e.message.orEmpty()
            return when {
                "HTTP 401" in text || "HTTP 403" in text -> T.arr.keyRejected
                // A followed redirect to a sign-in page reads as HTML where JSON was expected.
                Regex("HTTP 30\\d").containsMatchIn(text) || e is kotlinx.serialization.SerializationException || e is IllegalStateException && !text.startsWith("Arr HTTP") -> T.arr.redirected
                text.startsWith("Arr HTTP") -> fallback
                else -> T.arr.unreachable(io.ktor.http.Url(connection.url).let { "${it.host}:${it.port}" })
            }
        }
        // Fork: independent endpoints settle together, so an unreachable host costs one timeout, not two.
        return coroutineScope {
            val queue = async {
                try { client.queue() to null } catch (e: CancellationException) { throw e }
                catch (e: Exception) { emptyList<ArrQueueItem>() to reason(e, T.arr.queueFailed) }
            }
            val calendar = async {
                val start = clock.now()
                try { client.calendar(start.toString(), (start + 30.days).toString()) to null }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { emptyList<ArrCalendarItem>() to reason(e, T.arr.calendarFailed) }
            }
            val (queued, queueError) = queue.await()
            val (upcoming, calendarError) = calendar.await()
            ArrServiceUi(service, true, queued, upcoming,
                listOfNotNull(queueError, calendarError).distinct().takeIf { it.isNotEmpty() }?.joinToString("\n"))
        }
    }

    /** Fork: blank input never replaces a working key; validation runs before any secret store write. */
    fun connect(service: ArrService, url: String, apiKey: String) {
        val connection = try { ArrConnection(url, apiKey) } catch (_: Exception) {
            mutable.value = mutable.value.copy(message = T.arr.invalidConnection); return
        }
        write { connections.put(service, connection) }
    }

    fun disconnect(service: ArrService) = write { connections.delete(service) }

    /** Fork: copies Seerr's own Sonarr/Radarr addresses and keys, so nothing has to be typed on a remote. */
    fun importFromSeerr() {
        val source = seerrImport ?: return
        scope.launch {
            val found = try { source() } catch (e: CancellationException) { throw e }
            catch (e: com.edde746.plezy.seerr.SeerrException.Permission) { mutable.value = mutable.value.copy(message = T.arr.seerrImportDenied); return@launch }
            catch (_: Exception) { mutable.value = mutable.value.copy(message = T.arr.seerrImportFailed); return@launch }
            if (found.isEmpty()) { mutable.value = mutable.value.copy(message = T.arr.seerrImportNone); return@launch }
            write { found.forEach { (service, connection) -> connections.put(service, connection) } }
        }
    }
    private fun write(action: suspend () -> Unit) {
        // Fork: edits can interrupt reads, but a second edit must never cancel a secure-store write.
        val previous = writeJob
        writeJob = scope.launch {
            previous?.join()
            job?.cancelAndJoin()
            mutable.value = mutable.value.copy(loading = true, message = null)
            try { action() } catch (e: CancellationException) { throw e } catch (_: Exception) {
                mutable.value = mutable.value.copy(loading = false, message = T.arr.storageFailed); return@launch
            }
            job = scope.launch {
                val rows = coroutineScope { ArrService.entries.map { service -> async { load(service) } }.awaitAll() }
                mutable.value = ArrUiState(rows, loading = false)
            }
        }
    }
    fun messageShown() { mutable.value = mutable.value.copy(message = null) }
    fun close() = scope.cancel()
}
