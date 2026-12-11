package com.edde746.plezy.monitoring

import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.*

internal class DelugeBackend(private val transport: ServiceHttp, private val connection: ServiceConnection, private val session: ServiceSession) : DownloadBackend {
    override val capabilities = DownloadCapabilities(globalPause = false, history = false)
    private var requestId = 0L
    override suspend fun queue(): DownloadQueue {
        var result = updateUi()
        if ((result["connected"] as? JsonPrimitive)?.booleanOrNull != true || result["torrents"] is JsonNull) { ensureDaemon(); result = updateUi(false) }
        if ((result["connected"] as? JsonPrimitive)?.booleanOrNull != true) throw ServiceException(ServiceFailure.COMMAND)
        val torrents = result["torrents"] as? JsonObject ?: return DownloadQueue(emptyList(), speed(result))
        val rows = torrents.entries.take(1000).mapNotNull { (id, value) ->
            if (!validHash(id)) return@mapNotNull null; val row = value as? JsonObject ?: return@mapNotNull null
            val status = row.text("state"); val state = delugeState(status); val eta = row.number("eta")?.toLong()
            DownloadItem(id, row.text("name").orEmpty(), row.number("progress")?.div(100.0)?.toFloat()?.coerceIn(0f, 1f), row.nonnegative("download_payload_rate"), eta?.takeIf { it > 0 }?.let(::formatEta), ((row.number("total_wanted") ?: 0.0) - (row.number("total_done") ?: 0.0)).coerceAtLeast(0.0).toLong(), state == DownloadState.PAUSED, status, state)
        }.distinctBy { it.id }
        return DownloadQueue(rows, speed(result).takeIf { it > 0 } ?: rows.sumOf { it.bytesPerSecond ?: 0L })
    }
    override suspend fun setPaused(id: String?, paused: Boolean) {
        val primary = if (id == null) if (paused) "core.pause_session" else "core.resume_session" else if (paused) "core.pause_torrents" else "core.resume_torrents"
        val fallback = if (id == null) if (paused) "core.pause_all_torrents" else "core.resume_all_torrents" else if (paused) "core.pause_torrent" else "core.resume_torrent"
        val args = if (id == null) JsonArray(emptyList()) else { require(validHash(id)); params(JsonArray(listOf(JsonPrimitive(id)))) }
        val response = rpc(primary, args); if (response.code == 2) command(fallback, args) else check(response)
    }
    override suspend fun remove(id: String, deleteData: Boolean) { require(validHash(id)); command("core.remove_torrent", params(id, deleteData)) }
    private suspend fun updateUi(ensure: Boolean = true): JsonObject = rpc("web.update_ui", params(fields(), buildJsonObject {}), ensure).result as? JsonObject ?: invalid()
    private suspend fun command(method: String, params: JsonArray = JsonArray(emptyList())) = check(rpc(method, params))
    private fun check(response: RpcResponse) { if (response.code != null || (response.result as? JsonPrimitive)?.booleanOrNull == false) throw ServiceException(ServiceFailure.COMMAND) }
    private suspend fun rpc(method: String, params: JsonArray = JsonArray(emptyList()), ensureDaemon: Boolean = true): RpcResponse {
        if (session.authFailed) throw ServiceException(ServiceFailure.AUTH); if (session.token == null) { login(); if (ensureDaemon) ensureDaemon() }
        repeat(2) { attempt ->
            val response = raw(method, params)
            if (response.code in 3..5) throw ServiceException(ServiceFailure.COMMAND)
            if (response.code != 1) return response
            if (attempt == 0) { session.token = null; login(); if (ensureDaemon) ensureDaemon() }
        }
        session.authFailed = true
        throw ServiceException(ServiceFailure.AUTH)
    }
    private suspend fun login() {
        // A proxy 401 in front of the web UI is as final as a rejected password.
        val response = try { raw("auth.login", params(connection.password), false) }
            catch (e: ServiceException) { if (e.failure == ServiceFailure.AUTH || e.failure == ServiceFailure.FORBIDDEN) session.authFailed = true; throw e }
        if ((response.result as? JsonPrimitive)?.booleanOrNull != true) { session.authFailed = true; throw ServiceException(ServiceFailure.AUTH) }; session.token = "_session_id=${transport.cookie(response.headers, "_session_id") ?: throw ServiceException(ServiceFailure.HANDSHAKE)}" }
    private suspend fun ensureDaemon() {
        if ((rpc("web.connected", ensureDaemon = false).result as? JsonPrimitive)?.booleanOrNull == true) return
        val hosts = rpc("web.get_hosts", ensureDaemon = false).result as? JsonArray ?: throw ServiceException(ServiceFailure.COMMAND)
        val id = hosts.mapNotNull { it as? JsonArray }.firstOrNull { row -> val candidate = (row.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: return@firstOrNull false; ((rpc("web.get_host_status", params(candidate), false).result as? JsonArray)?.getOrNull(1) as? JsonPrimitive)?.contentOrNull == "Online" }?.getOrNull(0)?.let { it as? JsonPrimitive }?.contentOrNull ?: throw ServiceException(ServiceFailure.COMMAND)
        command("web.connect", params(id))
    }
    private suspend fun raw(method: String, params: JsonArray, cookie: Boolean = true): RpcResponse {
        val body = buildJsonObject { put("method", method); put("params", params); put("id", ++requestId) }; val token = session.token; val headers = if (cookie && token != null) mapOf(HttpHeaders.Cookie to token) else emptyMap()
        val response = transport.exchange("json", json = body, headers = headers, basicAuth = false); val json = transport.parseJsonElement(response.body) as? JsonObject ?: invalid(); val error = json["error"] as? JsonObject
        return RpcResponse(json["result"], error?.number("code")?.toInt(), response.headers)
    }
    private fun fields() = JsonArray(listOf("name", "progress", "download_payload_rate", "eta", "total_wanted", "total_done", "state").map(::JsonPrimitive))
    private fun params(vararg values: Any): JsonArray = JsonArray(values.map { when (it) { is String -> JsonPrimitive(it); is Boolean -> JsonPrimitive(it); is JsonElement -> it; else -> error("unsupported") } })
    private fun speed(value: JsonObject) = (value["stats"] as? JsonObject)?.nonnegative("download_rate") ?: 0L
    private fun validHash(value: String) = value.isNotEmpty() && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    private fun invalid(): Nothing = throw ServiceException(ServiceFailure.INVALID)
    private data class RpcResponse(val result: JsonElement?, val code: Int?, val headers: io.ktor.http.Headers)
}

private fun delugeState(status: String?): DownloadState = when (status) {
    "Allocating", "Checking" -> DownloadState.CHECKING; "Downloading" -> DownloadState.DOWNLOADING; "Seeding" -> DownloadState.SEEDING
    "Paused" -> DownloadState.PAUSED; "Error" -> DownloadState.ERROR; "Queued" -> DownloadState.QUEUED; else -> DownloadState.OTHER
}
