package com.edde746.plezy.youtube

import com.edde746.plezy.net.readText
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Fork: One video card returned by a public Piped or Invidious API instance. */
data class YouTubeVideo(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String?,
    val durationSeconds: Int?,
    val isLive: Boolean = false,
    val views: Long? = null,
    val publishedText: String? = null,
) {
    /** Formatted duration badge (`LIVE`, `H:MM:SS`, `M:SS`), or null when unknown. */
    val formattedDuration: String? get() = YouTubeClient.formatDuration(durationSeconds, isLive)
}

/** Fork: Typed failure when a public YouTube API instance is unreachable or returns an unusable payload. */
open class YouTubeApiException(val instanceUrl: String, message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Fork: Key-less YouTube browse and search client speaking the public Piped and Invidious APIs.
 * Never embeds or downloads video streams; playback always hands off to SmartTube, YouTube, or the browser.
 */
class YouTubeClient(
    private val http: HttpClient,
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    suspend fun trending(instanceUrl: String, region: String = "US"): List<YouTubeVideo> {
        val base = normalizeInstanceUrl(instanceUrl) ?: throw YouTubeApiException(instanceUrl, "Invalid instance URL")
        val cleanRegion = region.trim().uppercase().takeIf { REGION_PATTERN.matches(it) } ?: "US"
        val preferPiped = prefersPiped(base)
        return fetchWithFallback(
            base = base,
            preferPiped = preferPiped,
            piped = {
                val url = URLBuilder("$base/trending").apply { parameters.append("region", cleanRegion) }.buildString()
                parsePipedTrending(getJson(base, url), base)
            },
            invidious = {
                val url = URLBuilder("$base/api/v1/trending").apply { parameters.append("region", cleanRegion) }.buildString()
                parseInvidiousVideos(getJson(base, url), base)
            },
        )
    }

    suspend fun search(instanceUrl: String, query: String): List<YouTubeVideo> {
        val base = normalizeInstanceUrl(instanceUrl) ?: throw YouTubeApiException(instanceUrl, "Invalid instance URL")
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val preferPiped = prefersPiped(base)
        return fetchWithFallback(
            base = base,
            preferPiped = preferPiped,
            piped = {
                val url = URLBuilder("$base/search").apply {
                    parameters.append("q", trimmed)
                    parameters.append("filter", "videos")
                }.buildString()
                parsePipedSearch(getJson(base, url), base)
            },
            invidious = {
                val url = URLBuilder("$base/api/v1/search").apply {
                    parameters.append("q", trimmed)
                    parameters.append("type", "video")
                }.buildString()
                parseInvidiousVideos(getJson(base, url), base)
            },
        )
    }

    private suspend fun fetchWithFallback(
        base: String,
        preferPiped: Boolean,
        piped: suspend () -> List<YouTubeVideo>,
        invidious: suspend () -> List<YouTubeVideo>,
    ): List<YouTubeVideo> {
        val primary = if (preferPiped) piped else invidious
        val secondary = if (preferPiped) invidious else piped
        return try {
            primary()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (first: EndpointMismatchException) {
            try {
                secondary()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (second: YouTubeApiException) {
                throw second
            } catch (second: Exception) {
                throw YouTubeApiException(base, "Instance request failed", second)
            }
        } catch (first: YouTubeApiException) {
            throw first
        } catch (first: Exception) {
            throw YouTubeApiException(base, "Instance request failed", first)
        }
    }

    private suspend fun getJson(base: String, url: String): String = withTimeout(REQUEST_TIMEOUT_MS) {
        http.prepareGet(url) {
            expectSuccess = false
            header(HttpHeaders.Accept, "application/json")
        }.execute { response ->
            val code = response.status.value
            if (code == 404 || code == 405) {
                throw EndpointMismatchException(base, "HTTP $code")
            }
            if (!response.status.isSuccess()) {
                throw YouTubeApiException(base, "HTTP $code")
            }
            val text = response.readText(MAX_RESPONSE_BYTES)
                ?: throw YouTubeApiException(base, "Response exceeded size limit")
            withContext(parseDispatcher) {
                val trimmed = text.trimStart()
                if (!trimmed.startsWith("[") && !trimmed.startsWith("{")) {
                    throw EndpointMismatchException(base, "Unexpected non-JSON response")
                }
                text
            }
        }
    }

    private class EndpointMismatchException(instanceUrl: String, message: String) : YouTubeApiException(instanceUrl, message)

    companion object {
        const val DEFAULT_INSTANCE_URL = "https://pipedapi.kavin.rocks"
        private const val REQUEST_TIMEOUT_MS = 15_000L
        private const val MAX_RESPONSE_BYTES = 2L * 1024L * 1024L
        private val VIDEO_ID_PATTERN = Regex("^[A-Za-z0-9_-]{6,64}$")
        private val REGION_PATTERN = Regex("^[A-Z]{2}$")
        private val SCHEME_PREFIX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:.*")
        private val HOST_WITH_PORT = Regex("^[A-Za-z0-9.\\-\\[\\]]+:\\d+(/.*)?$")
        private val INVIDIOUS_THUMB_QUALITY = listOf(
            "high", "hqdefault", "medium", "mqdefault", "sddefault", "maxres", "maxresdefault", "default",
        )

        /** Fork: Normalizes and validates a public Piped or Invidious API base URL; rejects unsafe or non-http(s) inputs. */
        fun normalizeInstanceUrl(raw: String): String? {
            val typed = raw.trim()
            if (typed.isEmpty() || typed.length > 2048 || typed.any { it.isISOControl() || it.isWhitespace() }) return null
            val candidate = when {
                typed.contains("://") -> {
                    if (!typed.startsWith("https://", ignoreCase = true) && !typed.startsWith("http://", ignoreCase = true)) return null
                    typed
                }
                SCHEME_PREFIX.matches(typed) && !HOST_WITH_PORT.matches(typed) -> return null
                else -> "https://$typed"
            }
            val url = try {
                Url(candidate)
            } catch (_: Exception) {
                return null
            }
            if (url.protocol != URLProtocol.HTTP && url.protocol != URLProtocol.HTTPS) return null
            if (url.host.isBlank() || !url.user.isNullOrEmpty() || !url.password.isNullOrEmpty()) return null
            if (!url.parameters.isEmpty() || url.fragment.isNotEmpty()) return null
            return url.toString().trimEnd('/')
        }

        /** Fork: Extracts and validates a YouTube video ID from an ID, relative `/watch?v=` path, `/shorts/`, or `youtu.be/` link. */
        fun extractVideoId(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (VIDEO_ID_PATTERN.matches(trimmed)) return trimmed
            val candidateUrl = when {
                trimmed.startsWith("/") -> "https://www.youtube.com$trimmed"
                trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true) -> trimmed
                else -> return null
            }
            val url = try {
                Url(candidateUrl)
            } catch (_: Exception) {
                return null
            }
            val host = url.host.lowercase().removePrefix("www.").removePrefix("m.")
            val segments = url.segments.filter { it.isNotBlank() }
            val id = when {
                host == "youtu.be" -> segments.firstOrNull()
                url.encodedPath.startsWith("/watch") -> url.parameters["v"]
                segments.firstOrNull() in setOf("shorts", "embed", "live") -> segments.getOrNull(1)
                else -> null
            }
            return id?.takeIf { VIDEO_ID_PATTERN.matches(it) }
        }

        /** Fork: Canonical YouTube watch URL for intent/browser handoff; returns null for invalid IDs. */
        fun watchUrl(videoId: String): String? =
            videoId.takeIf { VIDEO_ID_PATTERN.matches(it) }?.let { "https://www.youtube.com/watch?v=$it" }

        /** Fork: Formats a video duration in seconds as `M:SS`, `H:MM:SS`, or `LIVE`. */
        fun formatDuration(seconds: Int?, isLive: Boolean = false): String? {
            if (isLive || (seconds != null && seconds < 0)) return "LIVE"
            if (seconds == null || seconds <= 0) return null
            val hours = seconds / 3600
            val minutes = (seconds % 3600) / 60
            val secs = seconds % 60
            return if (hours > 0) {
                "$hours:${minutes.pad2()}:${secs.pad2()}"
            } else {
                "$minutes:${secs.pad2()}"
            }
        }

        /** Fork: Parses a Piped `/trending` JSON array into video cards. */
        fun parsePipedTrending(json: String, baseUrl: String): List<YouTubeVideo> {
            val array = parseJsonElement(json, baseUrl) as? JsonArray
                ?: throw EndpointMismatchException(baseUrl, "Expected JSON array")
            return parsePipedItems(array, baseUrl)
        }

        /** Fork: Parses a Piped `/search` JSON object (`{ "items": [...] }`) or array into video cards. */
        fun parsePipedSearch(json: String, baseUrl: String): List<YouTubeVideo> {
            val root = parseJsonElement(json, baseUrl)
            val array = when (root) {
                is JsonObject -> root["items"] as? JsonArray ?: throw EndpointMismatchException(baseUrl, "Missing items array")
                is JsonArray -> root
                else -> throw EndpointMismatchException(baseUrl, "Unexpected search payload")
            }
            return parsePipedItems(array, baseUrl)
        }

        /** Fork: Parses an Invidious `/api/v1/trending` or `/api/v1/search` JSON array into video cards. */
        fun parseInvidiousVideos(json: String, baseUrl: String): List<YouTubeVideo> {
            val array = parseJsonElement(json, baseUrl) as? JsonArray
                ?: throw EndpointMismatchException(baseUrl, "Expected JSON array")
            val results = mutableListOf<YouTubeVideo>()
            for (entry in array) {
                val obj = entry as? JsonObject ?: continue
                val type = obj.string("type")
                if (type != null && type != "video" && type != "shortVideo") continue
                val videoId = obj.string("videoId")?.let(::extractVideoId) ?: continue
                val title = obj.string("title")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val channel = obj.string("author")?.trim().orEmpty()
                val lengthSeconds = obj.int("lengthSeconds") ?: obj.int("duration")
                val liveNow = obj.bool("liveNow") == true || (lengthSeconds != null && lengthSeconds < 0)
                val rawThumb = pickInvidiousThumbnail(obj["videoThumbnails"] as? JsonArray)
                results += YouTubeVideo(
                    videoId = videoId,
                    title = title,
                    channel = channel,
                    thumbnailUrl = resolveThumbnail(rawThumb, baseUrl, videoId),
                    durationSeconds = lengthSeconds?.takeIf { it > 0 },
                    isLive = liveNow,
                    views = obj.long("viewCount"),
                    publishedText = obj.string("publishedText")?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
            return results.distinctBy { it.videoId }
        }

        private fun parsePipedItems(array: JsonArray, baseUrl: String): List<YouTubeVideo> {
            val results = mutableListOf<YouTubeVideo>()
            for (entry in array) {
                val obj = entry as? JsonObject ?: continue
                val type = obj.string("type")
                if (type != null && type != "stream" && type != "video") continue
                val rawId = obj.string("url") ?: obj.string("videoId") ?: continue
                val videoId = extractVideoId(rawId) ?: continue
                val title = obj.string("title")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val channel = (obj.string("uploaderName") ?: obj.string("author"))?.trim().orEmpty()
                val duration = obj.int("duration") ?: obj.int("lengthSeconds")
                val isLive = obj.bool("live") == true || obj.bool("isLive") == true || (duration != null && duration < 0)
                val rawThumb = obj.string("thumbnail") ?: pickInvidiousThumbnail(obj["videoThumbnails"] as? JsonArray)
                results += YouTubeVideo(
                    videoId = videoId,
                    title = title,
                    channel = channel,
                    thumbnailUrl = resolveThumbnail(rawThumb, baseUrl, videoId),
                    durationSeconds = duration?.takeIf { it > 0 },
                    isLive = isLive,
                    views = obj.long("views") ?: obj.long("viewCount"),
                    publishedText = (obj.string("uploadedDate") ?: obj.string("publishedText"))?.trim()?.takeIf { it.isNotEmpty() },
                )
            }
            return results.distinctBy { it.videoId }
        }

        private fun parseJsonElement(json: String, baseUrl: String): JsonElement = try {
            Json.parseToJsonElement(json)
        } catch (e: Exception) {
            throw YouTubeApiException(baseUrl, "Invalid JSON response", e)
        }

        private fun pickInvidiousThumbnail(thumbnails: JsonArray?): String? {
            if (thumbnails == null || thumbnails.isEmpty()) return null
            val objects = thumbnails.mapNotNull { it as? JsonObject }
            for (quality in INVIDIOUS_THUMB_QUALITY) {
                val match = objects.firstOrNull { it.string("quality").equals(quality, ignoreCase = true) }
                val url = match?.string("url")?.trim()?.takeIf { it.isNotEmpty() }
                if (url != null) return url
            }
            return objects.firstNotNullOfOrNull { it.string("url")?.trim()?.takeIf { s -> s.isNotEmpty() } }
        }

        private fun resolveThumbnail(raw: String?, baseUrl: String, videoId: String): String {
            val trimmed = raw?.trim().orEmpty()
            return when {
                trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true) -> trimmed
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("/") -> "${baseUrl.trimEnd('/')}$trimmed"
                else -> "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            }
        }

        private fun prefersPiped(baseUrl: String): Boolean = try {
            Url(baseUrl).host.contains("piped", ignoreCase = true)
        } catch (_: Exception) {
            false
        }

        private fun Int.pad2(): String = toString().padStart(2, '0')
        private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
        private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
        private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    }
}
