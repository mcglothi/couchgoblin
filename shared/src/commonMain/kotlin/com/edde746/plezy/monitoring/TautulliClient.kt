package com.edde746.plezy.monitoring

import com.edde746.plezy.strings.T
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.*

/** Fork: deliberately contains only fields needed for the read-only health screen, no user emails or IPs. */
data class StreamingSession(val id: String, val user: String, val title: String, val player: String,
    val decision: String, val reason: String?, val quality: String, val bandwidthKbps: Long)
/** Fork: bandwidth remains in Tautulli’s kbps, never mixed with download bytes per second. */
data class StreamingActivity(val sessions: List<StreamingSession>, val bandwidthKbps: Long)

/** Fork: activity is the only Tautulli command exposed to the app. */
class TautulliClient(http: HttpClient, private val connection: ServiceConnection,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AutoCloseable {
    private val transport = ServiceHttp(http, connection, dispatcher)
    override fun close() = transport.close()
    /** Auth/capability probe which does not depend on Plex activity payloads. */
    suspend fun test() { response("get_tautulli_info") }
    suspend fun activity(): StreamingActivity {
        val response = response("get_activity")
        val data = response["data"] as? JsonObject ?: throw ServiceException(ServiceFailure.INVALID)
        val sessions = data["sessions"] as? JsonArray ?: JsonArray(emptyList())
        val rows = sessions.take(1000).mapIndexedNotNull { index, element ->
            val row = element as? JsonObject ?: return@mapIndexedNotNull null
            val decision = when (row.text("transcode_decision")?.lowercase()) {
                "direct play" -> T.monitoring.directPlay
                "copy", "direct stream" -> T.monitoring.directStream
                "transcode" -> T.monitoring.transcode
                else -> T.monitoring.unknown
            }
            val conversions = listOf("video" to T.monitoring.video, "audio" to T.monitoring.audio, "subtitle" to T.monitoring.subtitles, "container" to T.monitoring.container).mapNotNull { (key, label) ->
                val action = row.text("${key}_decision")?.lowercase()
                if (action !in listOf("transcode", "burn", "copy") || action == "copy" && key != "container") null else {
                    val from = row.text("${key}_codec") ?: if (key == "container") row.text("container") else null
                    val to = row.text("stream_${key}_codec") ?: if (key == "container") row.text("stream_container") else null
                    "$label: ${listOfNotNull(from, to).joinToString(" → ").ifBlank { if (action == "burn") T.monitoring.burned else if (action == "copy") T.monitoring.copied else T.monitoring.converted }}"
                }
            }
            val reason = if (decision == T.monitoring.directPlay) null else row.text("transcode_reason") ?: row.text("transcode_decision_reason")
                ?: conversions.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.let { T.monitoring.observedConversion(it) } ?: T.monitoring.reasonUnavailable
            StreamingSession(row.text("session_key") ?: row.text("session_id") ?: index.toString(), row.text("friendly_name") ?: row.text("user").orEmpty(),
                row.text("full_title") ?: listOfNotNull(row.text("grandparent_title"), row.text("title")).joinToString(" · "),
                row.text("player").orEmpty(), decision, reason,
                listOfNotNull(row.text("quality_profile"), row.text("stream_video_full_resolution") ?: row.text("stream_video_resolution")).joinToString(" · ").ifBlank { T.monitoring.unknown }, row.nonnegative("bandwidth"))
        }.distinctBy { it.id }
        return StreamingActivity(rows, data.number("total_bandwidth")?.coerceAtLeast(0.0)?.toLong() ?: rows.sumOf { it.bandwidthKbps })
    }
    private suspend fun response(command: String): JsonObject {
        val root = transport.request(if (connection.url.endsWith("/api/v2", ignoreCase = true)) "" else "api/v2", mapOf("cmd" to command, "apikey" to connection.apiKey)).first
        val response = root?.get("response") as? JsonObject ?: throw ServiceException(ServiceFailure.INVALID)
        if (response.text("result") != "success") {
            val message = response.text("message").orEmpty()
            throw ServiceException(if (message.contains("key", true) || message.contains("auth", true)) ServiceFailure.AUTH else ServiceFailure.COMMAND)
        }
        return response
    }
}
