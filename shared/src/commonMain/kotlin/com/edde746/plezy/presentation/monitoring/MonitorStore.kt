package com.edde746.plezy.presentation.monitoring

import com.edde746.plezy.monitoring.*
import com.edde746.plezy.servers.childScope
import com.edde746.plezy.strings.T
import io.ktor.client.HttpClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Fork: credentials never enter screen state; endpoint failures are independent of other clients and history. */
data class MonitorRow(val service: MonitorService, val connected: Boolean = false, val queue: DownloadQueue? = null,
    val history: List<DownloadItem> = emptyList(), val activity: StreamingActivity? = null,
    val error: String? = null, val historyError: String? = null, val capabilities: DownloadCapabilities? = null)
/** Fork: a control may be busy independently of the periodic refresh. */
data class MonitorUiState(val rows: List<MonitorRow>, val loading: Boolean = false, val busy: Boolean = false, val message: String? = null)

/** Fork: all polling belongs to the caller's visible-screen coroutine, never to a retained navigation entry. */
class MonitorStore(private val connections: ServiceConnections, private val http: HttpClient, parent: CoroutineScope,
    private val services: List<MonitorService>, private val foreground: Flow<Boolean> = flowOf(true),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val scope = parent.childScope()
    private val mutable = MutableStateFlow(MonitorUiState(services.map { MonitorRow(it) }))
    val state = mutable.asStateFlow()
    private var read: Job? = null
    private var write: Job? = null
    private val writes = Mutex()
    // Fork: filled once so concurrent per-service loads only read it; writes replace values under the write lock.
    private val sessions: MutableMap<MonitorService, ServiceSession> = services.associateWithTo(LinkedHashMap()) { ServiceSession() }
    private var visible = false

    fun refresh(): Job {
        if (write?.isActive == true) return write!!
        return startRead()
    }

    private fun startRead(): Job = read?.takeIf { it.isActive } ?: scope.launch {
        mutable.value = mutable.value.copy(loading = true)
        try {
            val rows = coroutineScope { services.map { service -> async { load(service) } }.awaitAll() }
            mutable.value = mutable.value.copy(rows = rows)
        } finally { mutable.value = mutable.value.copy(loading = false) }
    }.also { read = it }

    /** Fork: cancellation on tab change, navigation, or backgrounding also cancels an in-flight HTTP read. */
    suspend fun pollWhileVisible() {
        try {
            foreground.collectLatest { visible ->
                if (!visible) { read?.cancelAndJoin(); return@collectLatest }
                this.visible = true
                try { while (currentCoroutineContext().isActive) { refresh().join(); delay(5_000) } }
                finally { this.visible = false; read?.cancelAndJoin() }
            }
        } finally { read?.cancelAndJoin() }
    }

    private suspend fun load(service: MonitorService): MonitorRow {
        val connection = try { connections.get(service) } catch (e: CancellationException) { throw e }
            catch (_: Exception) { return MonitorRow(service, error = T.arr.storageFailed) } ?: return MonitorRow(service)
        fun reason(e: Exception) = serviceError(e, connection.url, service)
        if (service == MonitorService.TAUTULLI) {
            val client = TautulliClient(http, connection, dispatcher)
            return try { MonitorRow(service, true, activity = client.activity()) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { MonitorRow(service, true, error = reason(e)) }
                finally { client.close() }
        }
        val client = DownloadClient(http, connection, service, dispatcher, sessions.getValue(service))
        return try {
            coroutineScope {
                val queue = async {
                    try { client.queue() to null } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { null to reason(e) }
                }
                val history = async {
                    try { client.history() to null } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { emptyList<DownloadItem>() to reason(e) }
                }
                val (downloads, error) = queue.await()
                val (completed, historyError) = history.await()
                MonitorRow(service, true, downloads, completed, error = error, historyError = historyError, capabilities = client.capabilities)
            }
        } finally { client.close() }
    }

    fun connect(service: MonitorService, url: String, key: String = "", username: String = "", password: String = "") {
        require(service in services)
        val connection = try { ServiceConnection(url, key, username, password).validate(service) }
            catch (_: Exception) { mutable.value = mutable.value.copy(message = T.monitoring.invalidConnection); return }
        change { connections.put(service, connection); sessions[service] = ServiceSession() }
    }
    fun disconnect(service: MonitorService) { require(service in services); change { connections.delete(service); sessions[service] = ServiceSession() } }

    /** Fork: serialize controls with connection writes and refresh only after the server accepts the command. */
    fun setPaused(service: MonitorService, id: String?, paused: Boolean) {
        if (mutable.value.busy || service !in services) return
        change {
            val connection = connections.get(service) ?: return@change
            val client = DownloadClient(http, connection, service, dispatcher, sessions.getValue(service))
            try { client.setPaused(id, paused) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.value = mutable.value.copy(message = serviceError(e, connection.url, service)) }
            finally { client.close() }
        }
    }

    fun remove(service: MonitorService, id: String, deleteData: Boolean) {
        if (mutable.value.busy || service !in services) return
        change {
            val connection = connections.get(service) ?: return@change
            val client = DownloadClient(http, connection, service, dispatcher, sessions.getValue(service))
            try { client.remove(id, deleteData) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutable.value = mutable.value.copy(message = serviceError(e, connection.url, service)) }
            finally { client.close() }
        }
    }

    private fun change(action: suspend () -> Unit) {
        write = scope.launch {
            writes.withLock {
                read?.cancelAndJoin()
                mutable.value = mutable.value.copy(busy = true, message = null)
                try { action() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { mutable.value = mutable.value.copy(message = T.arr.storageFailed) }
                finally { mutable.value = mutable.value.copy(busy = false) }
                if (visible) startRead()
            }
        }
    }
    fun messageShown() { mutable.value = mutable.value.copy(message = null) }
    fun close() = scope.cancel()
}
