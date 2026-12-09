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
    private val clock: Clock = Clock.System,
) {
    private val scope = parent.childScope()
    private val mutable = MutableStateFlow(ArrUiState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    init { refresh() }

    fun refresh() {
        if (job?.isActive == true) return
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
        val client = ArrClient(http, connection, service)
        var error: String? = null
        val queue = try { client.queue() } catch (e: CancellationException) { throw e } catch (_: Exception) { error = T.arr.queueFailed; emptyList() }
        val start = clock.now()
        val calendar = try { client.calendar(start.toString(), (start + 30.days).toString()) } catch (e: CancellationException) { throw e } catch (_: Exception) {
            error = listOfNotNull(error, T.arr.calendarFailed).joinToString("\n"); emptyList()
        }
        return ArrServiceUi(service, true, queue, calendar, error)
    }

    /** Fork: blank input never replaces a working key; validation runs before any secret store write. */
    fun connect(service: ArrService, url: String, apiKey: String) {
        val connection = try { ArrConnection(url, apiKey) } catch (_: Exception) {
            mutable.value = mutable.value.copy(message = T.arr.invalidConnection); return
        }
        write { connections.put(service, connection) }
    }

    fun disconnect(service: ArrService) = write { connections.delete(service) }
    private fun write(action: suspend () -> Unit) {
        if (mutable.value.loading) return
        job?.cancel()
        mutable.value = mutable.value.copy(loading = true, message = null)
        job = scope.launch {
            try { action() } catch (e: CancellationException) { throw e } catch (_: Exception) {
                mutable.value = mutable.value.copy(loading = false, message = T.arr.storageFailed); return@launch
            }
            val rows = coroutineScope { ArrService.entries.map { service -> async { load(service) } }.awaitAll() }
            mutable.value = ArrUiState(rows, loading = false)
        }
    }
    fun messageShown() { mutable.value = mutable.value.copy(message = null) }
    fun close() = scope.cancel()
}
