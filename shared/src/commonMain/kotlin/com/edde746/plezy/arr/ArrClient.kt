package com.edde746.plezy.arr

import com.edde746.plezy.log.LogRedaction
import com.edde746.plezy.net.readText
import com.edde746.plezy.secrets.SecretStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.delete
import io.ktor.client.request.prepareGet
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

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

/** Fork: the distinct calendar meanings Arr exposes, kept typed through to the UI. */
enum class CalendarEventKind { EPISODE, SEASON_PREMIERE, SEASON_FINALE, SERIES_FINALE, CINEMA, DIGITAL, PHYSICAL }

/** Fork: one Sonarr episode or one Radarr release date; date-only movie releases deliberately have no [instant]. */
data class CalendarEvent(
    val id: Int,
    val service: ArrService,
    val kind: CalendarEventKind,
    val title: String,
    val subtitle: String?,
    val date: LocalDate,
    val instant: Instant?,
    val hasFile: Boolean,
    val seriesOrMovieId: Int?,
    /** Fork: the episode's or movie's synopsis, for the full-screen day view. */
    val overview: String? = null,
)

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

    /** Fork: removes one Arr queue item, optionally blocklisting its release and removing downloaded data. */
    suspend fun removeQueueItem(id: Int, deleteData: Boolean, blocklist: Boolean) {
        withTimeoutOrNull(30_000) {
            val target = URLBuilder("${connection.url}/api/v3/queue/$id").apply {
                parameters.append("removeFromClient", "true")
                parameters.append("blocklist", blocklist.toString())
                parameters.append("skipRedownload", blocklist.toString())
                parameters.append("changeCategory", "false")
                parameters.append("deleteData", deleteData.toString())
            }.buildString()
            http.delete(target) {
                expectSuccess = false
                header("X-Api-Key", connection.apiKey)
            }.also { response -> check(response.status.value in 200..299) { "Arr HTTP ${response.status.value}" } }
        } ?: error("Arr request timed out")
    }

    /** Fork: fetch a local calendar-date range; Radarr's date-only values never cross a timezone boundary. */
    suspend fun calendar(start: LocalDate, endExclusive: LocalDate, timeZone: TimeZone = TimeZone.currentSystemDefault()): List<CalendarEvent> {
        val data = get("calendar", mapOf(
            "start" to start.atStartOfDayIn(timeZone).toString(),
            "end" to endExclusive.atStartOfDayIn(timeZone).toString(),
            "includeSeries" to "true", "unmonitored" to "false",
        )) as? JsonArray ?: error("Invalid Arr calendar")
        return data.flatMap { parseCalendarItem(it.jsonObject, service, timeZone) }
            .filter { it.date >= start && it.date < endExclusive }
            .distinctBy { listOf(it.service, it.id, it.kind, it.date) }
            .sortedWith(compareBy<CalendarEvent> { it.date }.thenBy { it.instant?.toString().orEmpty() }.thenBy { it.title })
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

/** Fork: parses date-only Radarr releases as written and real Sonarr instants in the chosen device timezone. */
internal fun parseCalendarItem(json: JsonObject, service: ArrService, timeZone: TimeZone = TimeZone.currentSystemDefault()): List<CalendarEvent> {
    val id = json.int("id") ?: return emptyList()
    val series = json["series"] as? JsonObject
    val movie = service == ArrService.RADARR
    val title = if (movie) json.text("title") else series?.text("title") ?: json.text("title")
    if (title.isNullOrBlank()) return emptyList()
    val hasFile = json.boolean("hasFile") ?: false
    if (movie) {
        // Radarr sends UTC midnight as a stand-in for a calendar day. Preserve its YYYY-MM-DD verbatim.
        return listOfNotNull(
            movieEvent(json.text("inCinemas"), CalendarEventKind.CINEMA, id, title, hasFile, json.text("overview")),
            movieEvent(json.text("digitalRelease"), CalendarEventKind.DIGITAL, id, title, hasFile, json.text("overview")),
            movieEvent(json.text("physicalRelease"), CalendarEventKind.PHYSICAL, id, title, hasFile, json.text("overview")),
        )
    }
    val instant = json.text("airDateUtc")?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val date = instant?.toLocalDateTime(timeZone)?.date ?: json.text("airDate")?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?: return emptyList()
    val finale = json.text("finaleType")?.lowercase()
    val kind = when (finale) {
        "series" -> CalendarEventKind.SERIES_FINALE
        "season" -> CalendarEventKind.SEASON_FINALE
        else -> if (json.int("episodeNumber") == 1) CalendarEventKind.SEASON_PREMIERE else CalendarEventKind.EPISODE
    }
    return listOf(CalendarEvent(id, service, kind, title, listOfNotNull(json.episodeNumber(), json.text("title")).joinToString(" · ").ifBlank { null }, date, instant, hasFile, series?.int("id"), json.text("overview")?.takeIf { it.isNotBlank() }))
}

/** Fork: creates each typed Radarr release while retaining its movie identity and file state. */
private fun movieEvent(dateText: String?, kind: CalendarEventKind, id: Int, title: String, hasFile: Boolean, overview: String? = null): CalendarEvent? {
    val date = dateText?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    return CalendarEvent(id, ArrService.RADARR, kind, title, null, date, null, hasFile, id, overview?.takeIf { it.isNotBlank() })
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.episodeNumber(): String? = int("episodeNumber")?.let { "S${int("seasonNumber") ?: 0} E$it" }
