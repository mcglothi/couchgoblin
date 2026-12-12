package com.edde746.plezy.monitoring

import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

enum class DownloadState { DOWNLOADING, SEEDING, PAUSED, QUEUED, CHECKING, STALLED, COMPLETED, ERROR, OTHER }

data class DownloadItem(
    val id: String, val name: String, val progress: Float?, val bytesPerSecond: Long?,
    val eta: String?, val bytesLeft: Long?, val paused: Boolean, val status: String?,
    val state: DownloadState = DownloadState.OTHER,
)
data class DownloadQueue(val items: List<DownloadItem>, val bytesPerSecond: Long, val paused: Boolean? = null)

/** In-memory only, never persisted, never logged. */
class ServiceSession { internal var token: String? = null; internal var authFailed: Boolean = false }

internal interface DownloadBackend {
    val capabilities: DownloadCapabilities
    suspend fun queue(): DownloadQueue
    suspend fun history(): List<DownloadItem> = emptyList()
    suspend fun setPaused(id: String?, paused: Boolean)
    suspend fun remove(id: String, deleteData: Boolean)
    fun close() {}
}

data class DownloadCapabilities(
    val itemPause: Boolean = true, val globalPause: Boolean = false, val remove: Boolean = true,
    val removeWithData: Boolean = true, val history: Boolean = false,
)

class DownloadClient(http: HttpClient, connection: ServiceConnection, service: MonitorService,
    dispatcher: CoroutineDispatcher = Dispatchers.Default, session: ServiceSession = ServiceSession(),
) : AutoCloseable {
    private val transport = ServiceHttp(http, connection, dispatcher)
    private val backend: DownloadBackend = when (service) {
        MonitorService.SABNZBD -> SabnzbdBackend(transport, connection, session)
        MonitorService.TRANSMISSION -> TransmissionBackend(transport, connection, session)
        MonitorService.QBITTORRENT -> QBittorrentBackend(transport, connection, session)
        MonitorService.NZBGET -> NzbGetBackend(transport, connection, session)
        MonitorService.DELUGE -> DelugeBackend(transport, connection, session)
        MonitorService.RTORRENT -> RTorrentBackend(transport, connection, session)
        MonitorService.TAUTULLI -> error("Not a download client")
    }
    init { require(service in MonitorService.downloadClients) }
    val capabilities get() = backend.capabilities
    /** A lightweight identity probe where supported, followed by the normal authenticated operation. */
    suspend fun test() {
        if (backend is SabnzbdBackend) backend.test()
        backend.queue()
    }
    suspend fun queue() = backend.queue()
    suspend fun history() = backend.history()
    suspend fun setPaused(id: String?, paused: Boolean) = backend.setPaused(id, paused)
    suspend fun remove(id: String, deleteData: Boolean) = backend.remove(id, deleteData)
    override fun close() { backend.close(); transport.close() }
}

internal fun formatEta(seconds: Long): String = "${seconds / 3600}:${(seconds / 60 % 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
