package com.edde746.plezy.monitoring

import kotlinx.serialization.json.*

internal class SabnzbdBackend(private val transport: ServiceHttp, private val connection: ServiceConnection, private val session: ServiceSession) : DownloadBackend {
    override val capabilities = DownloadCapabilities(globalPause = true, history = true)
    override suspend fun queue(): DownloadQueue {
        val json = sab("queue", mapOf("start" to "0", "limit" to "1000"))["queue"] as? JsonObject ?: invalid()
        val speed = ((json.number("kbpersec") ?: 0.0).coerceAtLeast(0.0) * 1024).toLong()
        val rows = (json["slots"] as? JsonArray ?: invalid()).take(1000).mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val id = row.text("nzo_id") ?: return@mapNotNull null
            val size = row.number("mb"); val left = row.number("mbleft")
            val progress = if (size != null && size > 0 && left != null) ((size - left) / size).toFloat().coerceIn(0f, 1f) else row.number("percentage")?.div(100)?.toFloat()?.coerceIn(0f, 1f)
            val status = row.text("status"); val state = sabState(status)
            val itemSpeed = row.number("kbpersec")?.let { (it.coerceAtLeast(0.0) * 1024).toLong() } ?: if (state == DownloadState.DOWNLOADING) speed else 0L
            DownloadItem(id, row.text("filename").orEmpty(), progress, itemSpeed, row.text("timeleft"), left?.coerceAtLeast(0.0)?.times(1024 * 1024)?.toLong(), state == DownloadState.PAUSED, status, state)
        }.distinctBy { it.id }
        return DownloadQueue(rows, speed, (json["paused"] as? JsonPrimitive)?.booleanOrNull ?: false)
    }
    override suspend fun history(): List<DownloadItem> = ((sab("history", mapOf("start" to "0", "limit" to "25"))["history"] as? JsonObject ?: invalid())["slots"] as? JsonArray ?: invalid()).take(25).mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        if (!row.text("status").equals("Completed", true)) return@mapNotNull null
        DownloadItem(row.text("nzo_id") ?: return@mapNotNull null, row.text("name").orEmpty(), 1f, 0, null, 0, false, row.text("status"), DownloadState.COMPLETED)
    }.distinctBy { it.id }
    override suspend fun setPaused(id: String?, paused: Boolean) {
        val action = if (paused) "pause" else "resume"
        val data = if (id == null) sab(action) else sab("queue", mapOf("name" to action, "value" to id))
        if ((data["status"] as? JsonPrimitive)?.booleanOrNull != true) throw ServiceException(ServiceFailure.COMMAND)
    }
    override suspend fun remove(id: String, deleteData: Boolean) {
        val query = buildMap { put("name", "delete"); put("value", id); if (deleteData) put("del_files", "1") }
        if ((sab("queue", query)["status"] as? JsonPrimitive)?.booleanOrNull != true) throw ServiceException(ServiceFailure.COMMAND)
    }
    /** Small authenticated capability probe; queue remains the operational auth check. */
    suspend fun test() {
        sab("version")
    }
    private suspend fun sab(mode: String, query: Map<String, String> = emptyMap()): JsonObject {
        val basePath = if (connection.url.endsWith("/api", ignoreCase = true)) "" else "api"
        val result = transport.request(basePath, query + mapOf("mode" to mode, "output" to "json", "apikey" to connection.apiKey)).first ?: invalid()
        if ((result["status"] as? JsonPrimitive)?.booleanOrNull == false || result.text("error") != null) {
            val error = result.text("error").orEmpty()
            throw ServiceException(if (error.contains("key", true) || error.contains("authoriz", true)) ServiceFailure.AUTH else ServiceFailure.COMMAND)
        }
        return result
    }
    private fun invalid(): Nothing = throw ServiceException(ServiceFailure.INVALID)
}

private fun sabState(status: String?): DownloadState = when (status?.lowercase()) {
    "downloading" -> DownloadState.DOWNLOADING; "paused" -> DownloadState.PAUSED; "queued", "grabbing" -> DownloadState.QUEUED
    "checking" -> DownloadState.CHECKING; "completed" -> DownloadState.COMPLETED; "failed", "error" -> DownloadState.ERROR; "stalled" -> DownloadState.STALLED
    else -> DownloadState.OTHER
}
