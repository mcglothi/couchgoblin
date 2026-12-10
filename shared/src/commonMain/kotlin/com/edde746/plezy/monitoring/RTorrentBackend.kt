package com.edde746.plezy.monitoring

import kotlinx.serialization.json.*

/** Uses ruTorrent's httprpc JSON modes rather than its raw XML-RPC proxy, avoiding an XML parser in commonMain. */
internal class RTorrentBackend(private val transport: ServiceHttp, private val connection: ServiceConnection, private val session: ServiceSession) : DownloadBackend {
    override val capabilities = DownloadCapabilities(globalPause = false)
    override suspend fun queue(): DownloadQueue {
        val root = call(mapOf("mode" to "list")) as? JsonObject ?: invalid()
        val torrents = when (val value = root["t"]) { is JsonObject -> value; is JsonArray -> if (value.isEmpty()) buildJsonObject {} else invalid(); else -> invalid() }
        val rows = torrents.entries.take(1000).mapNotNull { (hash, rawValues) ->
            if (!hash.matches(HEX_HASH)) return@mapNotNull null
            val values = rawValues as? JsonArray ?: return@mapNotNull null
            val sizeChunks = values.longAt(7) ?: return@mapNotNull null; val completedChunks = values.longAt(6) ?: return@mapNotNull null
            val open = values.longAt(0) ?: return@mapNotNull null; val checking = values.longAt(1) ?: return@mapNotNull null; val stateFlag = values.longAt(3) ?: return@mapNotNull null; val active = values.longAt(28) ?: return@mapNotNull null; val hashing = values.longAt(23) ?: return@mapNotNull null
            val left = values.longAt(19)?.coerceAtLeast(0) ?: return@mapNotNull null; val rate = values.longAt(12)?.coerceAtLeast(0) ?: return@mapNotNull null
            val message = values.textAt(29); val trackerFailure = message == "Tracker: [Tried all trackers.]"
            val state = when { !message.isNullOrBlank() && !trackerFailure -> DownloadState.ERROR; checking != 0L -> DownloadState.CHECKING; hashing != 0L -> DownloadState.QUEUED; open == 0L || stateFlag == 0L || active == 0L -> DownloadState.PAUSED; completedChunks == sizeChunks -> DownloadState.SEEDING; else -> DownloadState.DOWNLOADING }
            val paused = open == 0L || stateFlag == 0L || active == 0L
            val label = when { open == 0L -> "Stopped"; !message.isNullOrBlank() && !trackerFailure -> message; else -> null }
            DownloadItem(hash.uppercase(), values.textAt(4).orEmpty(), if (sizeChunks > 0) (completedChunks.toDouble() / sizeChunks).toFloat().coerceIn(0f, 1f) else null, rate, if (rate > 0 && left > 0) formatEta(left / rate) else null, left, paused, label, state)
        }.distinctBy { it.id }
        return DownloadQueue(rows, rows.sumOf { it.bytesPerSecond ?: 0L })
    }
    override suspend fun setPaused(id: String?, paused: Boolean) { call(mapOf("mode" to if (paused) "pause" else "start", "hash" to validHash(id))) }
    override suspend fun remove(id: String, deleteData: Boolean) { call(mapOf("mode" to if (deleteData) "removewithdata" else "remove", "hash" to validHash(id))) }
    private suspend fun call(form: Map<String, String>): JsonElement {
        if (session.authFailed) throw ServiceException(ServiceFailure.AUTH)
        try {
            val response = transport.exchange("plugins/httprpc/action.php", form = form, basicAuth = connection.username.isNotEmpty())
            val value = transport.parseJsonElement(response.body)
            if (form["mode"] != "list" && value !is JsonArray) invalid()
            return value
        } catch (error: ServiceException) { if (error.failure == ServiceFailure.AUTH) session.authFailed = true; throw error }
    }
    private fun validHash(id: String?): String = id?.takeIf { it.matches(HEX_HASH) }?.uppercase() ?: throw ServiceException(ServiceFailure.COMMAND)
    private fun invalid(): Nothing = throw ServiceException(ServiceFailure.INVALID)
    private companion object { val HEX_HASH = Regex("^[0-9a-fA-F]{40}$") }
}
private fun JsonArray.longAt(index: Int): Long? = (getOrNull(index) as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
private fun JsonArray.textAt(index: Int): String? = (getOrNull(index) as? JsonPrimitive)?.contentOrNull
