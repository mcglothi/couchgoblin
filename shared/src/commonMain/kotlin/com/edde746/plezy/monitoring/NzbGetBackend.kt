package com.edde746.plezy.monitoring

import kotlinx.serialization.json.*

internal class NzbGetBackend(private val transport: ServiceHttp, private val connection: ServiceConnection, private val session: ServiceSession) : DownloadBackend {
    override val capabilities = DownloadCapabilities(globalPause = true)
    private var requestId = 0L
    override suspend fun queue(): DownloadQueue {
        val groups = rpc("listgroups", JsonArray(listOf(JsonPrimitive(0)))) as? JsonArray ?: invalid()
        val status = rpc("status", JsonArray(emptyList())) as? JsonObject ?: invalid()
        val rate = nzbRate(status)
        val downloading = groups.mapNotNull { it as? JsonObject }.count { it.text("Status") in setOf("DOWNLOADING", "FETCHING") }
        val rows = groups.take(1000).mapNotNull { element ->
            val group = element as? JsonObject ?: return@mapNotNull null
            val id = group.nzbId() ?: return@mapNotNull null
            val rawStatus = group.text("Status") ?: return@mapNotNull null
            val state = nzbState(rawStatus); val fileSize = nzbBytes(group, "FileSizeLo", "FileSizeHi", "FileSizeMB"); val left = nzbBytes(group, "RemainingSizeLo", "RemainingSizeHi", "RemainingSizeMB")
            val progress = if (fileSize > 0) ((fileSize - left).toDouble() / fileSize).toFloat().coerceIn(0f, 1f) else null
            val active = state == DownloadState.DOWNLOADING; val itemRate = if (active && downloading == 1) rate else if (active) null else 0L
            DownloadItem(id.toString(), group.text("NZBName").orEmpty(), progress, itemRate, if (active && rate > 0 && left > 0) formatEta(left / rate) else null, left, state == DownloadState.PAUSED, rawStatus, state)
        }.distinctBy { it.id }
        return DownloadQueue(rows, rate, (status["DownloadPaused"] as? JsonPrimitive)?.booleanOrNull ?: false)
    }
    override suspend fun setPaused(id: String?, paused: Boolean) {
        val result = if (id == null) rpc(if (paused) "pausedownload" else "resumedownload", JsonArray(emptyList())) else {
            val numericId = id.toLongOrNull()?.takeIf { it >= 0 } ?: throw ServiceException(ServiceFailure.COMMAND)
            rpc("editqueue", JsonArray(listOf(JsonPrimitive(if (paused) "GroupPause" else "GroupResume"), JsonPrimitive(""), JsonArray(listOf(JsonPrimitive(numericId))))))
        }
        if ((result as? JsonPrimitive)?.booleanOrNull != true) throw ServiceException(ServiceFailure.COMMAND)
    }
    override suspend fun remove(id: String, deleteData: Boolean) {
        val numericId = id.toLongOrNull()?.takeIf { it >= 0 } ?: throw ServiceException(ServiceFailure.COMMAND)
        val result = rpc("editqueue", JsonArray(listOf(JsonPrimitive(if (deleteData) "GroupFinalDelete" else "GroupDelete"), JsonPrimitive(""), JsonArray(listOf(JsonPrimitive(numericId))))))
        if ((result as? JsonPrimitive)?.booleanOrNull != true) throw ServiceException(ServiceFailure.COMMAND)
    }
    private suspend fun rpc(method: String, params: JsonArray): JsonElement {
        if (session.authFailed) throw ServiceException(ServiceFailure.AUTH)
        val body = buildJsonObject { put("method", method); put("params", params); put("id", ++requestId) }
        try {
            val response = transport.exchange("jsonrpc", json = body, basicAuth = connection.username.isNotEmpty())
            val result = transport.parseJsonElement(response.body) as? JsonObject ?: invalid()
            val fault = result["error"] as? JsonObject
            if (fault != null) throw ServiceException(if ((fault["code"] as? JsonPrimitive)?.longOrNull == 401L) ServiceFailure.FORBIDDEN else ServiceFailure.COMMAND)
            return result["result"] ?: invalid()
        } catch (error: ServiceException) { if (error.failure == ServiceFailure.AUTH) session.authFailed = true; throw error }
    }
    private fun JsonObject.nzbId(): Long? = (this["NZBID"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }
    private fun invalid(): Nothing = throw ServiceException(ServiceFailure.INVALID)
}

private fun nzbBytes(value: JsonObject, loName: String, hiName: String, mbName: String): Long {
    val lo = value.unsigned32(loName); val hi = value.unsigned32(hiName)
    if (lo != null && hi != null) return (hi * 4_294_967_296.0 + lo).coerceAtMost(Long.MAX_VALUE.toDouble()).toLong()
    return value.number(mbName)?.coerceAtLeast(0.0)?.times(1_048_576.0)?.coerceAtMost(Long.MAX_VALUE.toDouble())?.toLong() ?: 0L
}
private fun nzbRate(value: JsonObject): Long {
    val lo = value.unsigned32("DownloadRateLo"); val hi = value.unsigned32("DownloadRateHi")
    if (lo != null && hi != null) return (hi * 4_294_967_296.0 + lo).coerceAtMost(Long.MAX_VALUE.toDouble()).toLong()
    return value.number("DownloadRate")?.coerceAtLeast(0.0)?.coerceAtMost(Long.MAX_VALUE.toDouble())?.toLong() ?: 0L
}
private fun JsonObject.unsigned32(name: String): Double? = (this[name] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 && it <= 4_294_967_295.0 }
private fun nzbState(status: String): DownloadState = when (status) {
    "DOWNLOADING", "FETCHING" -> DownloadState.DOWNLOADING; "PAUSED" -> DownloadState.PAUSED
    "QUEUED", "PP_QUEUED", "QS_QUEUED" -> DownloadState.QUEUED
    "LOADING_PARS", "VERIFYING_SOURCES", "REPAIRING", "VERIFYING_REPAIRED" -> DownloadState.CHECKING
    "PP_FINISHED" -> DownloadState.COMPLETED
    else -> DownloadState.OTHER
}
