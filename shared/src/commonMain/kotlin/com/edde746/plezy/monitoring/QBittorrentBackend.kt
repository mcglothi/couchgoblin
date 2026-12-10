package com.edde746.plezy.monitoring

import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.*

internal class QBittorrentBackend(private val transport: ServiceHttp, private val connection: ServiceConnection, private val session: ServiceSession) : DownloadBackend {
    // Fork: no global paused state in the API, so no global pause button that could never render.
    override val capabilities = DownloadCapabilities(globalPause = false, history = false)
    private var webApiVersion: List<Int>? = null
    override suspend fun queue(): DownloadQueue {
        val rows = (json("api/v2/torrents/info") as? JsonArray ?: invalid()).take(1000).mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null; val id = row.text("hash")?.takeIf(::validHash) ?: return@mapNotNull null
            val status = row.text("state"); val state = qBittorrentState(status); val seconds = row.number("eta")?.toLong()
            DownloadItem(id, row.text("name").orEmpty(), row.number("progress")?.toFloat()?.coerceIn(0f, 1f), row.nonnegative("dlspeed"), seconds?.takeIf { it >= 0L && it != INFINITE_ETA }?.let(::formatEta), row.number("amount_left")?.coerceAtLeast(0.0)?.toLong(), state == DownloadState.PAUSED, status, state)
        }.distinctBy { it.id }
        return DownloadQueue(rows, rows.sumOf { it.bytesPerSecond ?: 0L })
    }
    override suspend fun setPaused(id: String?, paused: Boolean) {
        val hashes = id ?: "all"; if (id != null) require(validHash(id))
        val modern = versionAtLeast(2, 11); val action = if (paused) if (modern) "stop" else "pause" else if (modern) "start" else "resume"
        request("api/v2/torrents/$action", mapOf("hashes" to hashes))
    }
    override suspend fun remove(id: String, deleteData: Boolean) { require(validHash(id)); request("api/v2/torrents/delete", mapOf("hashes" to id, "deleteFiles" to deleteData.toString())) }
    private suspend fun json(path: String): JsonElement = transport.parseJsonElement(request(path).body)
    private suspend fun versionAtLeast(major: Int, minor: Int): Boolean {
        val version = webApiVersion ?: request("api/v2/app/webapiVersion").body.trim().split('.').mapNotNull { it.toIntOrNull() }.also { if (it.isEmpty()) invalid() else webApiVersion = it }
        return version.getOrElse(0) { 0 } > major || (version.getOrElse(0) { 0 } == major && version.getOrElse(1) { 0 } >= minor)
    }
    private suspend fun request(path: String, form: Map<String, String>? = null): ServiceResponse {
        if (session.authFailed) throw ServiceException(ServiceFailure.AUTH); if (session.token == null) login()
        repeat(2) { attempt ->
            val token = session.token ?: throw ServiceException(ServiceFailure.HANDSHAKE)
            val result = transport.exchange(path, form = form, headers = mapOf(HttpHeaders.Cookie to token), basicAuth = false, expectAuthStatus = false)
            if (result.status != 403 && result.status != 401) return result
            if (attempt == 0) { session.token = null; login() }
        }
        // A fresh session still refused (ban, proxy, CSRF): stop until the credentials change rather than relogging every poll.
        session.authFailed = true
        throw ServiceException(ServiceFailure.AUTH)
    }
    private suspend fun login() {
        if (session.authFailed) throw ServiceException(ServiceFailure.AUTH)
        val result = transport.exchange("api/v2/auth/login", form = mapOf("username" to connection.username, "password" to connection.password), basicAuth = false, expectAuthStatus = false)
        val accepted = result.status == 204 || (result.status == 200 && result.body.trim() == "Ok.")
        if (!accepted) { if (result.status in listOf(200, 401, 403)) session.authFailed = true; throw ServiceException(if (session.authFailed) ServiceFailure.AUTH else ServiceFailure.HTTP, result.status) }
        val name = result.headers.getAll(HttpHeaders.SetCookie)?.map { it.substringBefore(';').substringBefore('=').trim() }?.firstOrNull { it == "SID" || it.startsWith("QBT_SID_") } ?: throw ServiceException(ServiceFailure.HANDSHAKE)
        session.token = "$name=${transport.cookie(result.headers, name) ?: throw ServiceException(ServiceFailure.HANDSHAKE)}"
    }
    private fun validHash(value: String) = value.isNotEmpty() && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    private fun invalid(): Nothing = throw ServiceException(ServiceFailure.INVALID)
    private companion object { const val INFINITE_ETA = 8_640_000L }
}

private fun qBittorrentState(status: String?): DownloadState = when (status) {
    "pausedUP", "pausedDL", "stoppedUP", "stoppedDL" -> DownloadState.PAUSED
    "downloading", "forcedDL", "metaDL", "forcedMetaDL" -> DownloadState.DOWNLOADING
    "uploading", "forcedUP", "stalledUP" -> DownloadState.SEEDING
    "queuedUP", "queuedDL" -> DownloadState.QUEUED
    "stalledDL" -> DownloadState.STALLED
    "checkingUP", "checkingDL", "checkingResumeData" -> DownloadState.CHECKING
    "error", "missingFiles" -> DownloadState.ERROR
    else -> DownloadState.OTHER
}
