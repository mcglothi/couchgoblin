package com.edde746.plezy.profiles

import com.edde746.plezy.plex.PlexServer

/** Fork: inherit addresses and membership, never an owner's credentials or admin status.
 * PMS enforces the Home user's library sharing and rating restrictions with this user's token.
 * Cloud resources may supply a server-specific token; it takes precedence over the switched-user token.
 * A shared server that refuses that user remains a visible restriction, never an owner-token fallback.
 */
internal fun restrictedProfileServers(ownerServers: List<PlexServer>, userServers: List<PlexServer>, userToken: String): List<PlexServer> {
    require(userToken.isNotBlank())
    val scoped = userServers.associateBy { it.serverId }
    val result = ownerServers.map { owner ->
        (scoped[owner.serverId] ?: owner.copy(accessToken = userToken)).copy(owned = false)
    }
    val inherited = ownerServers.mapTo(HashSet()) { it.serverId }
    return result + userServers.filter { it.serverId !in inherited }.map { it.copy(owned = false) }
}
