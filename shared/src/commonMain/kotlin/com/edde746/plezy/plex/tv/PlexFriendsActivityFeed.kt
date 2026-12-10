package com.edde746.plezy.plex.tv

import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import kotlinx.coroutines.CancellationException

/** Fork: a friend's shared watch event, resolved to media accessible to the active Plex user. */
data class PlexFriendActivity(val friendName: String, val item: MediaItem)

/** Fork: cloud social activity is separate from PMS /status/sessions (which is not a friends feed).
 * Implementations must honor the active Home user's token, friendship and activity-sharing privacy.
 */
interface PlexFriendsActivityFeed {
    val available: Boolean
    suspend fun watching(session: PlexDiscoverSession): List<PlexFriendActivity>
}

/** Fork: fail closed until a reliable community-documented cloud endpoint and privacy contract are verified. */
object UnavailablePlexFriendsActivityFeed : PlexFriendsActivityFeed {
    // TODO: verify a documented Discover friends activity/watch-history endpoint, pagination, sharing permissions,
    // and managed-user behavior. Implement using PlexDiscoverClient's account headers/timeouts, resolve catalog IDs
    // to accessible library items, and add MockEngine fixtures before setting available=true. Never scrape tokens,
    // enumerate strangers, substitute server sessions, or use the owner's token for a restricted Home user.
    override val available = false
    override suspend fun watching(session: PlexDiscoverSession): List<PlexFriendActivity> = emptyList()
}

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
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { emptyList() }
}
