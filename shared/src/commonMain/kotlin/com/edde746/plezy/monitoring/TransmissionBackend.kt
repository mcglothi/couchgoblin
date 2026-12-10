package com.edde746.plezy.monitoring

import kotlinx.serialization.json.*

internal class TransmissionBackend(private val transport: ServiceHttp, private val connection: ServiceConnection, private val session: ServiceSession) : DownloadBackend {
    override val capabilities = DownloadCapabilities()
    override suspend fun queue(): DownloadQueue {
        val data = rpc("torrent-get", buildJsonObject { put("fields", JsonArray(listOf("id", "name", "rateDownload", "eta", "percentDone", "status", "leftUntilDone").map(::JsonPrimitive))) })
        val rows = (data["torrents"] as? JsonArray ?: invalid()).take(1000).mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val id = row.number("id")?.toInt()?.takeIf { it >= 0 } ?: return@mapNotNull null
            val code = row.number("status")?.toInt() ?: 0; val state = transmissionState(code)
            val eta = row.number("eta")?.toLong()?.takeIf { it >= 0 }?.let(::formatEta)
            DownloadItem(id.toString(), row.text("name").orEmpty(), row.number("percentDone")?.toFloat()?.coerceIn(0f, 1f), row.nonnegative("rateDownload"), eta, row.number("leftUntilDone")?.coerceAtLeast(0.0)?.toLong(), state == DownloadState.PAUSED, code.toString(), state)
        }.distinctBy { it.id }
        return DownloadQueue(rows, rows.sumOf { it.bytesPerSecond ?: 0 })
    }
    override suspend fun setPaused(id: String?, paused: Boolean) {
        val torrentId = requireNotNull(id?.toIntOrNull()?.takeIf { it >= 0 })
        rpc(if (paused) "torrent-stop" else "torrent-start", buildJsonObject { put("ids", JsonArray(listOf(JsonPrimitive(torrentId)))) })
    }
    override suspend fun remove(id: String, deleteData: Boolean) {
        val torrentId = id.toIntOrNull()?.takeIf { it >= 0 } ?: throw ServiceException(ServiceFailure.COMMAND)
        rpc("torrent-remove", buildJsonObject { put("ids", JsonArray(listOf(JsonPrimitive(torrentId)))); put("delete-local-data", deleteData) })
    }
    private suspend fun rpc(method: String, arguments: JsonObject): JsonObject {
        if (session.authFailed) throw ServiceException(ServiceFailure.AUTH)
        val body = buildJsonObject { put("method", method); put("arguments", arguments) }
        try {
            repeat(3) {
                val (result, newSession) = transport.request(path(), body = body, session = session.token)
                if (result != null) { if (result.text("result") != "success") throw ServiceException(ServiceFailure.COMMAND); return result["arguments"] as? JsonObject ?: buildJsonObject {} }
                session.token = newSession?.takeIf { it.isNotBlank() && it.length <= 512 && it.none(Char::isISOControl) } ?: throw ServiceException(ServiceFailure.HANDSHAKE)
            }
        } catch (error: ServiceException) {
            if (error.failure == ServiceFailure.AUTH) session.authFailed = true
            throw error
        }
        throw ServiceException(ServiceFailure.HANDSHAKE)
    }
    private fun path(): String = when { connection.url.endsWith("/rpc") -> ""; connection.url.endsWith("/transmission") -> "rpc"; else -> "transmission/rpc" }
    private fun invalid(): Nothing = throw ServiceException(ServiceFailure.INVALID)
}

private fun transmissionState(status: Int): DownloadState = when (status) { 0 -> DownloadState.PAUSED; 1, 2 -> DownloadState.CHECKING; 3, 5 -> DownloadState.QUEUED; 4 -> DownloadState.DOWNLOADING; 6 -> DownloadState.SEEDING; else -> DownloadState.OTHER }
