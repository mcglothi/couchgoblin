package com.edde746.plezy.arr

import com.edde746.plezy.log.LogRedaction
import com.edde746.plezy.net.readText
import com.edde746.plezy.secrets.SecretStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/** Fork: the two direct media managers; both speak the v3 API. */
enum class ArrService(val id: String, val title: String) { SONARR("sonarr", "Sonarr"), RADARR("radarr", "Radarr") }

/** Fork: a connection held only in secure storage; its string representation never includes credentials. */
class ArrConnection(url: String, apiKey: String) {
    val url: String = normalizeArrUrl(url)
    val apiKey: String = apiKey.trim().also {
        require(it.isNotEmpty() && it.length <= 512 && it.none(Char::isISOControl))
        LogRedaction.registerCustomValue(it)
    }
    override fun toString(): String = "ArrConnection([redacted])"
}

/** Fork: preserves reverse proxy base paths while rejecting embedded credentials and query strings. */
fun normalizeArrUrl(text: String): String {
    // Fork: a bare host or host:port is taken as http://, so nobody has to type the scheme on a remote.
    val typed = text.trim()
    val trimmed = if (typed.contains("://")) typed else "http://$typed"
    require(trimmed.length <= 2048 && (trimmed.startsWith("https://", true) || trimmed.startsWith("http://", true)))
    val url = Url(trimmed)
    require(url.protocol == URLProtocol.HTTP || url.protocol == URLProtocol.HTTPS)
    require(url.host.isNotBlank() && url.user.isNullOrEmpty() && url.password.isNullOrEmpty())
    require(url.parameters.isEmpty() && url.fragment.isEmpty())
    return url.toString().trimEnd('/')
}

/** Fork: URL and API key are stored together, scoped to the profile, outside database exports. */
class ArrConnections(private val secrets: SecretStore, private val profileId: String) {
    private fun key(service: ArrService) = "arr.$profileId.${service.id}"
    companion object {
        /** Fork: a process-local invalidation counter; no credentials or polling. */
        private val revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
        val changes: kotlinx.coroutines.flow.StateFlow<Long> = revision
    }
    /** Fork: reads a connection without publishing its API key in UI state. */
    suspend fun get(service: ArrService): ArrConnection? = secrets.get(key(service))?.let { bytes ->
        val value = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        ArrConnection(value.getValue("url").jsonPrimitive.content, value.getValue("apiKey").jsonPrimitive.content)
    }
    /** Fork: atomically replaces the URL and key within one secure storage entry. */
    suspend fun put(service: ArrService, connection: ArrConnection) {
        val value = buildJsonObject { put("url", connection.url); put("apiKey", connection.apiKey) }
        secrets.put(key(service), value.toString().encodeToByteArray())
        revision.value++
    }
    /** Fork: disconnects just this profile and service. */
    suspend fun delete(service: ArrService) {
        secrets.delete(key(service))
        revision.value++
    }
}

/** Fork: one download, with byte weighted progress and the service's remaining time. */
data class ArrQueueItem(val id: Int, val title: String, val status: String?, val progress: Float?, val timeLeft: String?)

/** Fork: a dated episode or a movie release; movie dates can be theatrical, digital or physical. */
data class ArrCalendarItem(val id: Int, val title: String, val episode: String?, val dates: List<String>)

/** Fork: only bounded GET requests, using the injected app HTTP client; remote error bodies never reach logs or UI. */
class ArrClient(private val http: HttpClient, private val connection: ArrConnection, private val service: ArrService,
    private val parseDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
) {
    /** Fork: loads up to 2000 queued downloads using the service's paging contract. */
    suspend fun queue(): List<ArrQueueItem> {
        val rows = mutableListOf<ArrQueueItem>()
        // Arr queues are paged. Bound the number of pages to protect a TV from a misconfigured server.
        for (page in 1..20) {
            val data = get("queue", mapOf("page" to "$page", "pageSize" to "100", "includeSeries" to "true", "includeEpisode" to "true", "includeMovie" to "true")).jsonObject
            val records = data["records"] as? JsonArray ?: error("Invalid Arr queue")
            rows += records.mapNotNull { parseQueueItem(it.jsonObject, service) }
            val total = data.int("totalRecords") ?: records.size
            if (page * 100 >= total || records.isEmpty()) break
        }
        return rows.distinctBy { it.id }
    }

    /** Fork: only dates within the requested ISO instant range are shown, ordered by the next release. */
    suspend fun calendar(start: String, end: String): List<ArrCalendarItem> {
        val data = get("calendar", mapOf("start" to start, "end" to end, "includeSeries" to "true", "unmonitored" to "false")) as? JsonArray ?: error("Invalid Arr calendar")
        val from = kotlin.time.Instant.parse(start)
        val until = kotlin.time.Instant.parse(end)
        return data.mapNotNull { parseCalendarItem(it.jsonObject, service) }.mapNotNull { item ->
            val dates = item.dates.filter { date ->
                val text = date.substringAfter('|')
                val instant = runCatching { kotlin.time.Instant.parse(if (text.length == 10) "${text}T00:00:00Z" else text) }.getOrNull()
                instant != null && instant >= from && instant <= until
            }
            item.copy(dates = dates).takeIf { dates.isNotEmpty() }
        }.distinctBy { it.id }.sortedBy { it.dates.minOf { date -> date.substringAfter('|') } }
    }

    private suspend fun get(path: String, query: Map<String, String>): JsonElement = withTimeoutOrNull(30_000) {
        val target = URLBuilder("${connection.url}/api/v3/$path").apply { query.forEach { (key, value) -> parameters.append(key, value) } }.buildString()
        http.prepareGet(target) {
            expectSuccess = false
            header("X-Api-Key", connection.apiKey)
        }.execute { response ->
            check(response.status.value in 200..299) { "Arr HTTP ${response.status.value}" }
            val text = response.readText(4 * 1024 * 1024) ?: error("Arr response too large")
            kotlinx.coroutines.withContext(parseDispatcher) { Json.parseToJsonElement(text) }
        }
    } ?: error("Arr request timed out")
}

/** Fork: handles movie and episode queue records without relying on the release title. */
internal fun parseQueueItem(json: JsonObject, service: ArrService): ArrQueueItem? {
    val id = json.int("id") ?: return null
    val media = json[if (service == ArrService.SONARR) "series" else "movie"] as? JsonObject
    val episode = json["episode"] as? JsonObject
    val title = listOfNotNull(media?.text("title"), episode?.episodeNumber()).joinToString(" · ").ifBlank { json.text("title").orEmpty() }
    val size = json["size"]?.jsonPrimitive?.doubleOrNull
    val left = json["sizeleft"]?.jsonPrimitive?.doubleOrNull ?: json["sizeLeft"]?.jsonPrimitive?.doubleOrNull
    val progress = if (size != null && size.isFinite() && size > 0 && left != null && left.isFinite()) ((size - left) / size).toFloat().coerceIn(0f, 1f) else null
    return ArrQueueItem(id, title, json.text("status"), progress, json.text("timeleft") ?: json.text("timeLeft"))
}

/** Fork: keeps every release date so the UI can distinguish cinema, digital and physical releases. */
internal fun parseCalendarItem(json: JsonObject, service: ArrService): ArrCalendarItem? {
    val id = json.int("id") ?: return null
    val series = json["series"] as? JsonObject
    val movie = service == ArrService.RADARR
    val title = if (movie) json.text("title") else series?.text("title") ?: json.text("title")
    val dates = if (movie) listOfNotNull(json.text("inCinemas")?.let { "cinema|$it" }, json.text("digitalRelease")?.let { "digital|$it" }, json.text("physicalRelease")?.let { "physical|$it" })
        else listOfNotNull(json.text("airDateUtc") ?: json.text("airDate"))
    return ArrCalendarItem(id, title.orEmpty(), if (movie) null else listOfNotNull(json.episodeNumber(), json.text("title")).joinToString(" · "), dates)
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.episodeNumber(): String? = int("episodeNumber")?.let { "S${int("seasonNumber") ?: 0} E$it" }
