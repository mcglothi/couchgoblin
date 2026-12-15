package com.edde746.plezy.plex.tv

import com.edde746.plezy.plex.firstObject
import com.edde746.plezy.plex.objectList
import com.edde746.plezy.plex.scalarString
import kotlinx.serialization.json.JsonObject

// Fork: the provider descriptor supplies the browsing entry points.
internal data class PlexVodPivot(val id: String, val title: String, val type: String, val key: String)

// Fork: reject foreign hosts and paid-only pivots before a caller sends account credentials.
internal fun parseVodPivots(provider: JsonObject): List<PlexVodPivot>? {
    val descriptor = provider["MediaProvider"].firstObject() ?: return null
    if (descriptor["identifier"].scalarString() != "tv.plex.provider.vod") return null
    return descriptor["Feature"].objectList()
        .filter { it["type"].scalarString() == "content" }
        .flatMap { it["Directory"].objectList() }
        .flatMap { it["Pivot"].objectList() }
        .mapNotNull { pivot ->
            if (pivot["requires"].scalarString()?.isNotBlank() == true) return@mapNotNull null
            val id = pivot["id"].scalarString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = pivot["title"].scalarString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val type = pivot["type"].scalarString()?.takeIf { it in setOf("hub", "list") } ?: return@mapNotNull null
            val key = pivot["key"].scalarString()?.takeIf { isVodPath(it) } ?: return@mapNotNull null
            PlexVodPivot(id, title, type, key)
        }.distinctBy { it.id }
}

// Fork: accept only provider-relative paths; reject encoded separators and traversal before attaching credentials.
internal fun isVodPath(path: String): Boolean = path.startsWith('/') && !path.startsWith("//") &&
    '\\' !in path && '%' !in path && path.substringBefore('?').split('/').none { it == ".." || it == "." }

// Fork: VOD identity stays separate from Discover even when both providers reuse a rating key.
const val VOD_ID_PREFIX = "vod:"

// Fork: a resolved clear stream; never let data-class diagnostics expose signed URLs or account headers.
class PlexVodStream(val url: String, val headers: Map<String, String>) {
    override fun toString(): String = "PlexVodStream(<redacted>)"
}

// Fork: the normal player has no VOD licence flow; reject DRM rather than silently failing in the player.
internal fun vodPartUrl(metadata: JsonObject): String? {
    if (hasVodDrm(metadata)) return null
    for (media in metadata["Media"].objectList()) {
        if (hasVodDrm(media)) continue
        for (part in media["Part"].objectList()) {
            if (hasVodDrm(part) || part["Stream"].objectList().any(::hasVodDrm)) continue
            val key = part["key"].scalarString() ?: continue
            val url = runCatching { io.ktor.http.Url(key) }.getOrNull()
            if (url != null && url.protocol.name == "https" && url.user.isNullOrEmpty() && url.password.isNullOrEmpty()) return key
            if (isVodPath(key)) return "https://vod.provider.plex.tv$key"
        }
    }
    return null
}

// Fork: licence-bearing media must use a DRM-aware player, which this VOD path cannot provide.
private fun hasVodDrm(value: JsonObject): Boolean =
    listOf("drm", "encrypted").any { key -> value[key].scalarString()?.lowercase()?.let { it !in listOf("0", "false", "", "none") } == true } ||
        listOf("drmType", "keySystem", "licenseUrl", "licenseKey").any { value[it].scalarString()?.isNotBlank() == true }
