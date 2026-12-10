package com.edde746.plezy.monitoring

import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.*

/** Fork: a shared TV queue model; unknown speed/ETA stays unknown rather than looking stalled. */
data class DownloadItem(
    val id: String, val name: String, val progress: Float?, val bytesPerSecond: Long?,
    val eta: String?, val bytesLeft: Long?, val paused: Boolean, val status: String?,
)
/** Fork: SAB exposes a global pause separately from the individual jobs’ pause state. */
data class DownloadQueue(val items: List<DownloadItem>, val bytesPerSecond: Long, val paused: Boolean? = null)

/** Fork: direct download controls use only SAB's documented queue modes and Transmission's legacy RPC contract. */
class DownloadClient(http: HttpClient, private val connection: ServiceConnection, private val service: MonitorService,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    private val transport = ServiceHttp(http, connection, dispatcher)
    private var session: String? = null
    init { require(service in MonitorService.downloadClients) }
    override fun close() = transport.close()

    suspend fun queue(): DownloadQueue = when (service) {
        MonitorService.SABNZBD -> {
            val json = sab("queue", mapOf("start" to "0", "limit" to "1000"))["queue"] as? JsonObject ?: invalid()
            val speed = ((json.number("kbpersec") ?: 0.0).coerceAtLeast(0.0) * 1024).toLong()
            val slots = json["slots"] as? JsonArray ?: invalid()
            val rows = slots.take(1000).mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val id = row.text("nzo_id") ?: return@mapNotNull null
                val size = row.number("mb")
                val left = row.number("mbleft")
                val progress = if (size != null && size > 0 && left != null) ((size - left) / size).toFloat().coerceIn(0f, 1f)
                    else row.number("percentage")?.div(100)?.toFloat()?.coerceIn(0f, 1f)
                val status = row.text("status")
                val paused = status.equals("Paused", true)
                // SAB exposes queue speed, not per-item speed. Only the downloading slot can use that rate.
                val itemSpeed = row.number("kbpersec")?.let { (it.coerceAtLeast(0.0) * 1024).toLong() }
                    ?: if (status.equals("Downloading", true)) speed else 0L
                DownloadItem(id, row.text("filename").orEmpty(), progress, itemSpeed, row.text("timeleft"),
                    left?.coerceAtLeast(0.0)?.times(1024 * 1024)?.toLong(), paused, status)
            }.distinctBy { it.id }
            DownloadQueue(rows, speed, (json["paused"] as? JsonPrimitive)?.booleanOrNull ?: false)
        }
        MonitorService.TRANSMISSION -> {
            val data = rpc("torrent-get", buildJsonObject {
                put("fields", JsonArray(listOf("id", "name", "rateDownload", "eta", "percentDone", "status", "leftUntilDone").map(::JsonPrimitive)))
            })
            val torrents = data["torrents"] as? JsonArray ?: invalid()
            val rows = torrents.take(1000).mapNotNull { element ->
                val row = element as? JsonObject ?: return@mapNotNull null
                val id = row.number("id")?.toInt()?.takeIf { it >= 0 } ?: return@mapNotNull null
                val status = row.number("status")?.toInt() ?: 0
                val eta = row.number("eta")?.toLong()?.takeIf { it >= 0 }?.let(::formatEta)
                DownloadItem(id.toString(), row.text("name").orEmpty(), row.number("percentDone")?.toFloat()?.coerceIn(0f, 1f),
                    row.nonnegative("rateDownload"), eta, row.number("leftUntilDone")?.coerceAtLeast(0.0)?.toLong(), status == 0, status.toString())
            }.distinctBy { it.id }
            DownloadQueue(rows, rows.sumOf { it.bytesPerSecond ?: 0 })
        }
        else -> error("Not a download client")
    }

    /** Fork: recently completed SAB jobs are separately loaded so a history failure cannot hide the live queue. */
    suspend fun history(): List<DownloadItem> {
        if (service != MonitorService.SABNZBD) return emptyList()
        val data = sab("history", mapOf("start" to "0", "limit" to "25"))["history"] as? JsonObject ?: invalid()
        val slots = data["slots"] as? JsonArray ?: invalid()
        return slots.take(25).mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            if (!row.text("status").equals("Completed", true)) return@mapNotNull null
            DownloadItem(row.text("nzo_id") ?: return@mapNotNull null, row.text("name").orEmpty(), 1f, 0, null, 0, false, row.text("status"))
        }.distinctBy { it.id }
    }

    /** Fork: null ID is SAB's global queue pause; a single Transmission ID never affects other torrents. */
    suspend fun setPaused(id: String?, paused: Boolean) {
        val action = if (paused) "pause" else "resume"
        if (service == MonitorService.SABNZBD) {
            val data = if (id == null) sab(action) else sab("queue", mapOf("name" to action, "value" to id))
            if ((data["status"] as? JsonPrimitive)?.booleanOrNull != true) throw ServiceException(ServiceFailure.COMMAND)
        } else {
            val torrentId = requireNotNull(id?.toIntOrNull()?.takeIf { it >= 0 })
            rpc(if (paused) "torrent-stop" else "torrent-start", buildJsonObject { put("ids", JsonArray(listOf(JsonPrimitive(torrentId)))) })
        }
    }

    private suspend fun sab(mode: String, query: Map<String, String> = emptyMap()): JsonObject {
        val result = transport.request("api", query + mapOf("mode" to mode, "output" to "json", "apikey" to connection.apiKey)).first ?: invalid()
        if ((result["status"] as? JsonPrimitive)?.booleanOrNull == false) {
            val error = result.text("error").orEmpty()
            throw ServiceException(if (error.contains("key", true) || error.contains("authoriz", true)) ServiceFailure.AUTH else ServiceFailure.COMMAND)
        }
        return result
    }
    private suspend fun rpc(method: String, arguments: JsonObject): JsonObject {
        val body = buildJsonObject { put("method", method); put("arguments", arguments) }
        // Two renewals cover an expired ID, but a broken server cannot trap the TV in a 409 loop.
        repeat(3) {
            val (result, newSession) = transport.request(transmissionPath(), body = body, session = session)
            if (result != null) {
                if (result.text("result") != "success") throw ServiceException(ServiceFailure.COMMAND)
                return result["arguments"] as? JsonObject ?: buildJsonObject {}
            }
            session = newSession?.takeIf { it.isNotBlank() && it.length <= 512 && it.none(Char::isISOControl) }
                ?: throw ServiceException(ServiceFailure.HANDSHAKE)
        }
        throw ServiceException(ServiceFailure.HANDSHAKE)
    }
    private fun transmissionPath(): String = when {
        connection.url.endsWith("/rpc") -> ""
        connection.url.endsWith("/transmission") -> "rpc"
        else -> "transmission/rpc"
    }
    private fun invalid(): Nothing = throw ServiceException(ServiceFailure.INVALID)
}

/** Fork: stable formatting for the seconds returned by Transmission, including durations over a day. */
internal fun formatEta(seconds: Long): String = "${seconds / 3600}:${(seconds / 60 % 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
