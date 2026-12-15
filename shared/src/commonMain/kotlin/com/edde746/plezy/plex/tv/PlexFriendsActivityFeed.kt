package com.edde746.plezy.plex.tv

import com.edde746.plezy.catalog.CatalogItem
import com.edde746.plezy.catalog.CatalogItemIds
import com.edde746.plezy.catalog.CatalogSourceId
import com.edde746.plezy.log.Log
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.plex.PLEX_PRODUCT
import com.edde746.plezy.plex.flexBoolOrNull
import com.edde746.plezy.plex.flexDouble
import com.edde746.plezy.plex.flexInt
import com.edde746.plezy.plex.objectList
import com.edde746.plezy.plex.scalarString
import com.edde746.plezy.presentation.ratings.formatRating
import com.edde746.plezy.strings.T
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Fork: what a Plex friend did to a title in the community activity feed. */
sealed interface PlexFriendAction {
    data object Watched : PlexFriendAction

    /** [stars] is on Plex's 5-star display scale (0.5–5.0, halved from the 1–10 wire rating). */
    data class Rated(val stars: Double) : PlexFriendAction
}

/** Fork: a friend's shared watch or rating event, carrying friend attribution and a Plex Discover or library item. */
data class PlexFriendActivity(
    val friendName: String,
    val item: MediaItem,
    val friendAvatarUrl: String? = null,
    val action: PlexFriendAction = PlexFriendAction.Watched,
    val activityId: String? = null,
    val date: String? = null,
) {
    /** Fork: compact action phrase shown beside the friend's name ("watched" or "rated N★"). */
    fun actionLabel(): String = when (action) {
        PlexFriendAction.Watched -> T.settings.friendsActivityWatched
        is PlexFriendAction.Rated -> T.settings.friendsActivityRated(formatRating(action.stars))
    }
}

/** Fork: cloud social activity is separate from PMS /status/sessions (which is not a friends feed).
 * Implementations must honor the active Home user's token, friendship and activity-sharing privacy.
 */
interface PlexFriendsActivityFeed {
    val available: Boolean
    suspend fun watching(session: PlexDiscoverSession): List<PlexFriendActivity>
}

/** Fork: fail closed when no cloud feed is wired (retained for tests and non-cloud fixtures). */
object UnavailablePlexFriendsActivityFeed : PlexFriendsActivityFeed {
    override val available = false
    override suspend fun watching(session: PlexDiscoverSession): List<PlexFriendActivity> = emptyList()
}

/**
 * Fork: Plex community GraphQL activity feed (`https://community.plex.tv/api`), using the same
 * `GetActivityFeed` operation and `ActivityWatchHistory` / `ActivityRating` types as Plex Web.
 * Fails closed on network, HTTP, timeout, or GraphQL errors and never logs the account token.
 */
class CommunityPlexFriendsActivityFeed(
    private val http: HttpClient,
    private val language: () -> String,
    private val requestTimeout: Duration = 15.seconds,
    private val endpoint: String = COMMUNITY_API_URL,
    private val limit: Int = DEFAULT_LIMIT,
    private val selfUserId: () -> String? = { null },
) : PlexFriendsActivityFeed {
    override val available: Boolean = true

    override suspend fun watching(session: PlexDiscoverSession): List<PlexFriendActivity> {
        if (!session.isUsable) return emptyList()
        val payload = buildActivityFeedRequest(limit.coerceIn(1, 50)).toString()
        val (status, body) = withTimeout(requestTimeout) {
            val response = http.post(endpoint) {
                contentType(ContentType.Application.Json)
                header("Accept", "application/json")
                header("X-Plex-Token", session.accessToken)
                header("X-Plex-Client-Identifier", session.clientIdentifier)
                header("X-Plex-Product", PLEX_PRODUCT)
                header("X-Plex-Version", "2")
                header("X-Plex-Language", language())
                setBody(payload)
            }
            response.status.value to response.bodyAsText()
        }
        if (status !in 200..299) {
            Log.w(TAG) { "Community activity feed returned HTTP $status" }
            return emptyList()
        }
        return parsePlexFriendsActivity(body, selfUserId())
    }

    companion object {
        private const val TAG = "PlexFriendsActivity"
        const val COMMUNITY_API_URL = "https://community.plex.tv/api"
        const val OPERATION_NAME = "GetActivityFeed"
        const val DEFAULT_LIMIT = 30

        /** Fork: Plex Web's GraphQL query for friends' watch history and ratings. */
        val ACTIVITY_FEED_QUERY: String = """
            query $OPERATION_NAME(${'$'}first: PaginationInt!, ${'$'}types: [ActivityType!]!, ${'$'}includeDescendants: Boolean = true, ${'$'}skipWatchSession: Boolean = true) {
              activityFeed(
                first: ${'$'}first
                types: ${'$'}types
                includeDescendants: ${'$'}includeDescendants
              ) {
                nodes {
                  __typename
                  id
                  date
                  metadataItem {
                    id
                    title
                    key
                    type
                    index
                    year
                    originallyAvailableAt
                    images {
                      coverArt
                      coverPoster
                      thumbnail
                      art
                    }
                    parent {
                      index
                      title
                      key
                      type
                      publishedAt
                      images {
                        coverArt
                        coverPoster
                        thumbnail
                        art
                      }
                    }
                    grandparent {
                      index
                      title
                      key
                      type
                      publishedAt
                      images {
                        coverArt
                        coverPoster
                        thumbnail
                        art
                      }
                    }
                  }
                  userV2 {
                    id
                    username
                    displayName
                    avatar
                    friendStatus
                    isMuted
                    isHidden
                    isBlocked
                  }
                  ... on ActivityRating {
                    rating
                  }
                  ... on ActivityWatchRating {
                    rating
                  }
                  ... on ActivityWatchHistory {
                    watchSession @skip(if: ${'$'}skipWatchSession)
                  }
                  ... on ActivityWatchSession {
                    episodeCount
                  }
                  ... on ActivityReview {
                    reviewRating: rating
                  }
                  ... on ActivityWatchReview {
                    reviewRating: rating
                  }
                }
                pageInfo {
                  endCursor
                  hasNextPage
                }
              }
            }
        """.trimIndent()

        val REQUESTED_TYPES: List<String> = listOf("WATCH_HISTORY", "WATCH_SESSION", "RATING", "WATCH_RATING")

        /** Fork: JSON request envelope posted to `https://community.plex.tv/api`. */
        fun buildActivityFeedRequest(first: Int = DEFAULT_LIMIT): JsonObject = buildJsonObject {
            put("operationName", OPERATION_NAME)
            put("query", ACTIVITY_FEED_QUERY)
            put(
                "variables",
                buildJsonObject {
                    put("first", first)
                    put("types", JsonArray(REQUESTED_TYPES.map(::JsonPrimitive)))
                    put("includeDescendants", true)
                    put("skipWatchSession", true)
                },
            )
        }
    }
}

/**
 * Fork: parses a Plex `community.plex.tv/api` GraphQL `activityFeed` response into friend activities.
 * Keeps only friends' watch and rating events, filters out muted/hidden/blocked/non-friend/self entries,
 * resolves episodes and seasons to their parent show's Discover identity for library guid matching, and
 * deduplicates by title while preserving recency order.
 */
fun parsePlexFriendsActivity(body: String, selfUserId: String? = null): List<PlexFriendActivity> {
    val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
    val data = root["data"] as? JsonObject ?: return emptyList()
    val feed = (data["activityFeed"] as? JsonObject)
        ?: ((data["userV2"] as? JsonObject)?.get("activityFeed") as? JsonObject)
        ?: return emptyList()
    val nodes = feed["nodes"].objectList()
    if (nodes.isEmpty()) return emptyList()

    val seenTitles = HashSet<String>()
    val results = ArrayList<PlexFriendActivity>(nodes.size)
    for (node in nodes) {
        val parsed = parseActivityNode(node, selfUserId) ?: continue
        if (seenTitles.add(parsed.item.globalKey)) results += parsed
    }
    return results
}

private fun parseActivityNode(node: JsonObject, selfUserId: String?): PlexFriendActivity? {
    val user = (node["userV2"] as? JsonObject) ?: (node["user"] as? JsonObject) ?: return null
    if (user["isMuted"].flexBoolOrNull() == true || user["isHidden"].flexBoolOrNull() == true || user["isBlocked"].flexBoolOrNull() == true) {
        return null
    }
    val userId = user["id"].trimmed()
    if (!selfUserId.isNullOrBlank() && userId == selfUserId) return null
    if ("friendStatus" in user) {
        val status = user["friendStatus"].trimmed()
        if (!status.equals("FRIENDS", ignoreCase = true)) return null
    }
    val friendName = user["displayName"].trimmed() ?: user["username"].trimmed() ?: return null
    val avatarUrl = user["avatar"].trimmed()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    val action = parseAction(node) ?: return null
    val metadata = node["metadataItem"] as? JsonObject ?: return null
    val item = parseActivityMediaItem(metadata) ?: return null

    return PlexFriendActivity(
        friendName = friendName,
        item = item,
        friendAvatarUrl = avatarUrl,
        action = action,
        activityId = node["id"].trimmed(),
        date = node["date"].trimmed(),
    )
}

private fun parseAction(node: JsonObject): PlexFriendAction? {
    val type = node["__typename"].trimmed() ?: return null
    val rawRating = node["rating"].flexDouble() ?: node["reviewRating"].flexDouble()
    val stars = rawRating?.takeIf { it > 0.0 }?.let { it.roundToInt().coerceIn(1, 10) / 2.0 }
    return when (type) {
        "ActivityWatchHistory", "ActivityWatchSession" -> PlexFriendAction.Watched
        "ActivityRating", "ActivityReview" -> stars?.let(PlexFriendAction::Rated)
        "ActivityWatchRating", "ActivityWatchReview" -> stars?.let(PlexFriendAction::Rated) ?: PlexFriendAction.Watched
        else -> null
    }
}

private fun parseActivityMediaItem(metadata: JsonObject): MediaItem? {
    val rawType = metadata["type"].trimmed()?.lowercase() ?: return null
    val images = metadata["images"] as? JsonObject
    val parent = metadata["parent"] as? JsonObject
    val parentImages = parent?.get("images") as? JsonObject
    val grandparent = metadata["grandparent"] as? JsonObject
    val grandparentImages = grandparent?.get("images") as? JsonObject

    val kind: MediaKind
    val discoverId: String
    val title: String
    val year: Int?
    val posterUrl: String?
    val backdropUrl: String?

    when (rawType) {
        "movie" -> {
            kind = MediaKind.MOVIE
            discoverId = metadata["id"].trimmed() ?: keySuffix(metadata["key"].trimmed()) ?: return null
            title = metadata["title"].trimmed() ?: return null
            year = metadata["year"].flexInt() ?: yearFromIso(metadata["originallyAvailableAt"].trimmed())
            posterUrl = firstImage(images, "coverPoster", "thumbnail")
            backdropUrl = firstImage(images, "art", "coverArt")
        }
        "show" -> {
            kind = MediaKind.SHOW
            discoverId = metadata["id"].trimmed() ?: keySuffix(metadata["key"].trimmed()) ?: return null
            title = metadata["title"].trimmed() ?: return null
            year = metadata["year"].flexInt() ?: yearFromIso(metadata["originallyAvailableAt"].trimmed())
            posterUrl = firstImage(images, "coverPoster", "thumbnail")
            backdropUrl = firstImage(images, "art", "coverArt")
        }
        "episode" -> {
            kind = MediaKind.SHOW
            discoverId = keySuffix(grandparent?.get("key").trimmed())
                ?: keySuffix(parent?.get("key").trimmed())
                ?: metadata["id"].trimmed()
                ?: return null
            title = grandparent?.get("title").trimmed() ?: metadata["title"].trimmed() ?: return null
            year = yearFromIso(grandparent?.get("publishedAt").trimmed())
                ?: metadata["year"].flexInt()
                ?: yearFromIso(metadata["originallyAvailableAt"].trimmed())
            posterUrl = firstImage(grandparentImages, "coverPoster", "thumbnail")
                ?: firstImage(parentImages, "coverPoster", "thumbnail")
                ?: firstImage(images, "coverPoster", "thumbnail")
            backdropUrl = firstImage(grandparentImages, "art", "coverArt")
                ?: firstImage(images, "art", "coverArt", "thumbnail")
        }
        "season" -> {
            kind = MediaKind.SHOW
            discoverId = keySuffix(parent?.get("key").trimmed())
                ?: metadata["id"].trimmed()
                ?: return null
            title = parent?.get("title").trimmed() ?: metadata["title"].trimmed() ?: return null
            year = yearFromIso(parent?.get("publishedAt").trimmed())
                ?: metadata["year"].flexInt()
                ?: yearFromIso(metadata["originallyAvailableAt"].trimmed())
            posterUrl = firstImage(parentImages, "coverPoster", "thumbnail")
                ?: firstImage(images, "coverPoster", "thumbnail")
            backdropUrl = firstImage(parentImages, "art", "coverArt")
                ?: firstImage(images, "art", "coverArt")
        }
        else -> return null
    }

    val guid = "plex://${if (kind == MediaKind.MOVIE) "movie" else "show"}/$discoverId"
    val catalogItem = CatalogItem(
        source = CatalogSourceId.PLEX,
        kind = kind,
        title = title,
        ids = CatalogItemIds(plex = discoverId),
        year = year,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
    )
    return catalogItem.toMediaItem().copy(guid = guid)
}

private fun kotlinx.serialization.json.JsonElement?.trimmed(): String? =
    scalarString()?.trim()?.ifEmpty { null }

private fun keySuffix(key: String?): String? =
    key?.substringAfterLast('/')?.trim()?.ifEmpty { null }

private fun firstImage(images: JsonObject?, vararg fields: String): String? {
    if (images == null) return null
    for (field in fields) {
        val url = images[field].trimmed()
        if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) return url
    }
    return null
}

private fun yearFromIso(value: String?): Int? =
    value?.take(4)?.toIntOrNull()?.takeIf { it in 1800..2200 }

/** Fork: the Home shelf makes no request while disabled, unsupported, or signed into only Jellyfin/Emby. */
suspend fun loadPlexFriendsActivity(
    enabled: Boolean,
    feed: PlexFriendsActivityFeed,
    session: suspend () -> PlexDiscoverSession?,
): List<PlexFriendActivity> {
    if (!enabled || !feed.available) return emptyList()
    val active = session()?.takeIf { it.isUsable } ?: return emptyList()
    return try {
        feed.watching(active).filter { it.item.backend == BackendKind.PLEX }.take(30)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
}
