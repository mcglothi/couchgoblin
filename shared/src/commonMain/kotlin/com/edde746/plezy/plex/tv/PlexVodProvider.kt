package com.edde746.plezy.plex.tv

import com.edde746.plezy.playback.session.PlayRequest
import com.edde746.plezy.plex.firstObject
import com.edde746.plezy.plex.objectList
import com.edde746.plezy.plex.scalarString
import io.ktor.http.Url
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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

// Fork: Widevine DRM parameters for Android ExoPlayer; never expose license URLs or auth headers in diagnostics.
class PlexVodDrm(
    val licenseUrl: String,
    val headers: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = "PlexVodDrm(<redacted>)"
    override fun equals(other: Any?): Boolean =
        other is PlexVodDrm && licenseUrl == other.licenseUrl && headers == other.headers
    override fun hashCode(): Int = 31 * licenseUrl.hashCode() + headers.hashCode()
}

// Fork: a resolved VOD stream (clear or Widevine DRM); never let diagnostics expose signed URLs or account headers.
class PlexVodStream(
    val url: String,
    val headers: Map<String, String>,
    val drm: PlexVodDrm? = null,
) {
    val isDrm: Boolean get() = drm != null
    override fun toString(): String = if (drm == null) "PlexVodStream(<redacted>)" else "PlexVodStream(drm=<redacted>)"
    override fun equals(other: Any?): Boolean =
        other is PlexVodStream && url == other.url && headers == other.headers && drm == other.drm
    override fun hashCode(): Int = 31 * (31 * url.hashCode() + headers.hashCode()) + (drm?.hashCode() ?: 0)
}

// Fork: parsed VOD media part before host credential attachment.
internal data class PlexVodParsedPart(val url: String, val drm: PlexVodDrm? = null) {
    override fun toString(): String = "PlexVodParsedPart(<redacted>)"
}

// Fork: route clear Free on Plex streams to the normal player and Widevine DRM streams to the Android DRM player.
internal fun routeVodStream(
    stream: PlexVodStream?,
    title: String?,
    playClear: (PlayRequest.Url) -> Unit,
    playDrm: (PlexVodStream, String?) -> Boolean,
): Boolean {
    if (stream == null) return false
    return if (stream.drm != null) {
        playDrm(stream, title)
    } else {
        playClear(PlayRequest.Url(stream.url, headers = stream.headers, title = title))
        true
    }
}

// Fork: clear-only lookup retained for non-DRM callers and tests.
internal fun vodPartUrl(metadata: JsonObject): String? =
    parseVodPart(metadata, allowDrm = false)?.takeIf { it.drm == null }?.url

// Fork: parse a clear or Widevine DASH part from Plex VOD decision/metadata JSON.
internal fun parseVodPart(
    metadata: JsonObject,
    container: JsonObject? = null,
    allowDrm: Boolean = false,
): PlexVodParsedPart? {
    val containerDrm = container?.let(::extractDrmInfo) ?: RawDrmInfo.EMPTY
    val metadataDrm = extractDrmInfo(metadata)

    var bestDrm: Pair<Int, PlexVodParsedPart>? = null
    fun recordDrm(score: Int, parsed: PlexVodParsedPart) {
        if (bestDrm == null || score > bestDrm!!.first) bestDrm = score to parsed
    }

    fun evaluateCandidate(
        manifestRaw: String?,
        protocolRaw: String?,
        scopesOuterToInner: List<RawDrmInfo>,
    ): PlexVodParsedPart? {
        val manifestUrl = resolveVodSafeUrl(manifestRaw) ?: return null
        val combined = scopesOuterToInner.fold(RawDrmInfo.EMPTY, RawDrmInfo::mergeWith)
        if (!combined.flagged) return PlexVodParsedPart(manifestUrl, drm = null)
        if (!allowDrm) return null
        if (combined.explicitNonWidevine && !combined.explicitWidevine) return null
        val protocol = protocolRaw?.trim()?.lowercase()
        val isDash = protocol == "dash" || manifestUrl.substringBefore('?').endsWith(".mpd", ignoreCase = true)
        if (!isDash) return null
        val licenseUrl = combined.licenseUrl
            ?: (if (!combined.unsafeLicensePresent && isDash) derivePlexVodLicenseUrl(manifestUrl) else null)
            ?: return null
        var score = 0
        if (combined.explicitWidevine) score += 4
        if (isDash) score += 2
        if (combined.licenseUrl != null) score += 1
        recordDrm(score, PlexVodParsedPart(manifestUrl, PlexVodDrm(licenseUrl, combined.headers)))
        return null
    }

    // Standard Plex Media[] -> Part[] (with optional Part.Stream[] DRM flags).
    for (media in metadata["Media"].objectList()) {
        val mediaDrm = extractDrmInfo(media)
        val mediaProtocol = media["protocol"].scalarString() ?: media["container"].scalarString()
        val parts = media["Part"].objectList()
        if (parts.isEmpty()) {
            val manifest = firstScalar(media, MANIFEST_KEYS)
            evaluateCandidate(manifest, mediaProtocol, listOf(containerDrm, metadataDrm, mediaDrm))
                ?.let { return it }
            continue
        }
        for (part in parts) {
            val partDrm = extractDrmInfo(part)
            val streamDrm = part["Stream"].objectList()
                .map(::extractDrmInfo)
                .fold(RawDrmInfo.EMPTY, RawDrmInfo::mergeWith)
            val partProtocol = part["protocol"].scalarString() ?: mediaProtocol
            val manifest = firstScalar(part, MANIFEST_KEYS)
            evaluateCandidate(manifest, partProtocol, listOf(containerDrm, metadataDrm, mediaDrm, partDrm, streamDrm))
                ?.let { return it }
        }
    }

    // Alternative Plex VOD streams[] array on metadata or container.
    val streamEntries = metadata["streams"].objectList() + container?.get("streams").objectList().orEmpty()
    for (entry in streamEntries) {
        val entryDrm = extractDrmInfo(entry)
        val protocol = entry["protocol"].scalarString() ?: entry["format"].scalarString()
        val manifest = firstScalar(entry, MANIFEST_KEYS)
        evaluateCandidate(manifest, protocol, listOf(containerDrm, metadataDrm, entryDrm))
            ?.let { return it }
    }

    return bestDrm?.second
}

// Fork: a decision may omit DRM fields returned in metadata. Preserve them on the selected media/part/stream.
internal fun inheritVodMetadata(decided: JsonObject, metadata: JsonObject): JsonObject {
    val merged = (metadata + decided).toMutableMap()
    for (key in listOf("Media", "Part", "Stream")) {
        val original = metadata[key].objectList()
        val selected = decided[key].objectList()
        if (selected.isEmpty()) continue
        merged[key] = JsonArray(selected.mapIndexed { index, item ->
            val id = item["id"].scalarString()
            val fallback = original.firstOrNull { id != null && it["id"].scalarString() == id }
                ?: original.getOrNull(index)?.takeIf { id == null || it["id"].scalarString() == null }
            if (fallback == null) item else inheritVodMetadata(item, fallback)
        })
    }
    return JsonObject(merged)
}

// Fork: bounded, key-only CGFreePlex diagnostics; signed URLs and header values never enter logs.
internal fun summarizeVodJsonKeys(element: JsonElement, maxDepth: Int = 5): String {
    fun summarize(node: JsonElement, depth: Int): String {
        if (depth >= maxDepth) return "{...}"
        return when (node) {
            is JsonObject -> node.entries.take(64).sortedBy { it.key }.joinToString(prefix = "{", postfix = "}") { (key, value) ->
                val name = key.take(64).takeIf { it.matches(Regex("[A-Za-z0-9_.-]+")) } ?: "<key>"
                if (value is JsonPrimitive) name else "$name:${summarize(value, depth + 1)}"
            }
            is JsonArray -> node.take(4).filterIsInstance<JsonObject>().joinToString(prefix = "[${node.size}:", postfix = "]") { summarize(it, depth) }
            is JsonPrimitive -> "<scalar>"
        }
    }
    return summarize(element, 0)
}

internal const val VOD_HOST = "vod.provider.plex.tv"

// Fork: accept only https URLs without credentials or safe provider-relative paths.
internal fun resolveVodSafeUrl(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if ('\r' in trimmed || '\n' in trimmed) return null
    if (isVodPath(trimmed.substringBefore('?'))) return "https://$VOD_HOST$trimmed"
    val url = runCatching { Url(trimmed) }.getOrNull() ?: return null
    return trimmed.takeIf { url.protocol.name == "https" && url.host.isNotBlank() && url.user.isNullOrEmpty() && url.password.isNullOrEmpty() }
}

// Fork: Plex VOD DASH parts on vod.provider.plex.tv follow -dash.mpd -> -dash/license when no explicit license key is sent.
private fun derivePlexVodLicenseUrl(manifestUrl: String): String? {
    val parsed = runCatching { Url(manifestUrl) }.getOrNull() ?: return null
    if (parsed.host != VOD_HOST) return null
    val pathPart = manifestUrl.substringAfter("https://$VOD_HOST").substringBefore('?')
    if (!pathPart.endsWith("-dash.mpd", ignoreCase = true) || !isVodPath(pathPart)) return null
    val query = manifestUrl.substringAfter('?', "")
    val licensePath = pathPart.dropLast(4) + "/license"
    return if (query.isEmpty()) "https://$VOD_HOST$licensePath" else "https://$VOD_HOST$licensePath?$query"
}

private data class RawDrmInfo(
    val flagged: Boolean = false,
    val explicitWidevine: Boolean = false,
    val explicitNonWidevine: Boolean = false,
    val licenseUrl: String? = null,
    val unsafeLicensePresent: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
) {
    fun mergeWith(inner: RawDrmInfo): RawDrmInfo = RawDrmInfo(
        flagged = flagged || inner.flagged,
        explicitWidevine = explicitWidevine || inner.explicitWidevine,
        explicitNonWidevine = (explicitNonWidevine && !inner.explicitWidevine) || inner.explicitNonWidevine,
        licenseUrl = inner.licenseUrl ?: licenseUrl,
        unsafeLicensePresent = (unsafeLicensePresent || inner.unsafeLicensePresent) && inner.licenseUrl == null && licenseUrl == null,
        headers = if (headers.isEmpty()) inner.headers else if (inner.headers.isEmpty()) headers else headers + inner.headers,
    )

    companion object {
        val EMPTY = RawDrmInfo()
    }
}

private fun extractDrmInfo(value: JsonObject): RawDrmInfo {
    var flagged = false
    var explicitWidevine = false
    var explicitNonWidevine = false
    var licenseUrl: String? = null
    var unsafeLicense = false
    val headers = linkedMapOf<String, String>()

    fun recordScheme(text: String) {
        val lower = text.trim().lowercase()
        if (lower in FALSY_DRM_VALUES) return
        flagged = true
        when {
            isWidevineText(lower) -> explicitWidevine = true
            isNonWidevineText(lower) -> explicitNonWidevine = true
        }
    }

    fun recordLicenseCandidate(raw: String, widevineHint: Boolean = false) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        flagged = true
        if (widevineHint) explicitWidevine = true
        val safe = resolveVodSafeUrl(trimmed)
        if (safe != null) {
            if (licenseUrl == null) licenseUrl = safe
        } else {
            unsafeLicense = true
        }
    }

    for (key in DRM_FLAG_KEYS) {
        val elem = value[key] ?: continue
        val scalar = elem.scalarString()
        if (scalar != null) recordScheme(scalar)
    }

    for (key in DRM_SCHEME_KEYS) {
        val scalar = value[key].scalarString() ?: continue
        if (scalar.isNotBlank()) recordScheme(scalar)
    }

    for (key in LICENSE_URL_KEYS) {
        val elem = value[key] ?: continue
        val scalar = elem.scalarString()
        if (scalar != null && scalar.isNotBlank()) {
            recordLicenseCandidate(scalar, widevineHint = key.lowercase().contains("widevine"))
        }
    }

    for (key in LICENSE_HEADER_KEYS) {
        val obj = value[key] as? JsonObject ?: continue
        headers.putAll(sanitizeHeaders(obj))
    }

    // Inspect nested DRM / License objects or arrays (e.g., Drm[], License[], drm: { widevine: { ... } }).
    for (nestedKey in NESTED_DRM_KEYS) {
        val nested = value[nestedKey] ?: continue
        if (nested is JsonPrimitive) continue
        val parsedNested = parseNestedDrmElement(nested)
        if (parsedNested.flagged) {
            flagged = true
            if (parsedNested.explicitWidevine) explicitWidevine = true
            if (parsedNested.explicitNonWidevine && !parsedNested.explicitWidevine) explicitNonWidevine = true
            if (licenseUrl == null && parsedNested.licenseUrl != null) licenseUrl = parsedNested.licenseUrl
            if (parsedNested.unsafeLicensePresent && licenseUrl == null) unsafeLicense = true
            for ((k, v) in parsedNested.headers) if (k !in headers) headers[k] = v
        }
    }

    return RawDrmInfo(
        flagged = flagged,
        explicitWidevine = explicitWidevine,
        explicitNonWidevine = explicitNonWidevine && !explicitWidevine,
        licenseUrl = licenseUrl,
        unsafeLicensePresent = unsafeLicense && licenseUrl == null,
        headers = headers,
    )
}

private fun parseNestedDrmElement(element: JsonElement): RawDrmInfo {
    if (element is JsonObject) {
        // Check if object is a scheme map like {"widevine": {...}, "fairplay": {...}}.
        val widevineEntry = element.entries.firstOrNull { isWidevineText(it.key.lowercase()) }
        if (widevineEntry != null) {
            val sub = widevineEntry.value
            return when (sub) {
                is JsonPrimitive -> {
                    val safe = resolveVodSafeUrl(sub.scalarString())
                    RawDrmInfo(
                        flagged = true,
                        explicitWidevine = true,
                        licenseUrl = safe,
                        unsafeLicensePresent = safe == null && !sub.scalarString().isNullOrBlank(),
                    )
                }
                is JsonObject -> parseSingleDrmObject(sub, forceWidevine = true)
                else -> RawDrmInfo(flagged = true, explicitWidevine = true)
            }
        }
        val hasSchemeKeys = element.keys.any { isNonWidevineText(it.lowercase()) }
        if (hasSchemeKeys) return RawDrmInfo(flagged = true, explicitNonWidevine = true)
        return parseSingleDrmObject(element, forceWidevine = false)
    }

    if (element is JsonArray) {
        val entries = element.mapNotNull { it as? JsonObject }.map { parseSingleDrmObject(it, forceWidevine = false) }
        if (entries.isEmpty()) return RawDrmInfo.EMPTY
        entries.firstOrNull { it.explicitWidevine && it.licenseUrl != null }?.let { return it }
        entries.firstOrNull { it.explicitWidevine }?.let { return it }
        entries.firstOrNull { !it.explicitNonWidevine && it.licenseUrl != null }?.let { return it }
        entries.firstOrNull { !it.explicitNonWidevine }?.let { return it }
        return RawDrmInfo(flagged = true, explicitNonWidevine = true)
    }

    return RawDrmInfo.EMPTY
}

private fun parseSingleDrmObject(obj: JsonObject, forceWidevine: Boolean): RawDrmInfo {
    var explicitWidevine = forceWidevine
    var explicitNonWidevine = false
    val schemeTexts = (DRM_SCHEME_KEYS + listOf("type", "system", "scheme", "name", "drm"))
        .mapNotNull { obj[it].scalarString()?.trim()?.lowercase() }
        .filter { it.isNotEmpty() && it !in FALSY_DRM_VALUES }
    for (text in schemeTexts) {
        if (isWidevineText(text)) explicitWidevine = true
        else if (isNonWidevineText(text)) explicitNonWidevine = true
    }

    val rawLicense = firstScalar(obj, LICENSE_URL_KEYS + listOf("url", "key", "uri", "serverUrl", "serverURL"))
    val licenseUrl = resolveVodSafeUrl(rawLicense)
    val unsafeLicense = rawLicense != null && licenseUrl == null

    val headers = linkedMapOf<String, String>()
    for (key in LICENSE_HEADER_KEYS + listOf("headers")) {
        val mapObj = obj[key] as? JsonObject ?: continue
        headers.putAll(sanitizeHeaders(mapObj))
    }

    val flagged = explicitWidevine || explicitNonWidevine || rawLicense != null || schemeTexts.isNotEmpty() || headers.isNotEmpty()
    val own = RawDrmInfo(
        flagged = flagged,
        explicitWidevine = explicitWidevine,
        explicitNonWidevine = explicitNonWidevine && !explicitWidevine,
        licenseUrl = licenseUrl,
        unsafeLicensePresent = unsafeLicense,
        headers = headers,
    )
    return NESTED_DRM_KEYS.mapNotNull { obj[it] }.filter { it !is JsonPrimitive }
        .map(::parseNestedDrmElement).fold(own, RawDrmInfo::mergeWith)
}

private fun sanitizeHeaders(obj: JsonObject): Map<String, String> = buildMap {
    for ((k, v) in obj) {
        val name = k.trim()
        val value = v.scalarString()?.trim() ?: continue
        if (name.isEmpty() || value.isEmpty()) continue
        if ('\r' in name || '\n' in name || '\r' in value || '\n' in value) continue
        put(name, value)
    }
}

private fun firstScalar(obj: JsonObject, keys: List<String>): String? =
    keys.firstNotNullOfOrNull { key -> obj[key].scalarString()?.trim()?.takeIf { it.isNotEmpty() } }

private fun isWidevineText(lower: String): Boolean =
    lower.contains("widevine") || lower == "edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"

private fun isNonWidevineText(lower: String): Boolean =
    lower.contains("fairplay") || lower.contains("playready") || lower.contains("clearkey") ||
        lower.contains("com.apple.fps") || lower.startsWith("skd")

private val FALSY_DRM_VALUES = setOf("0", "false", "", "none")
private val MANIFEST_KEYS = listOf("key", "manifestURL", "manifestUrl", "manifest_url", "url")
private val DRM_FLAG_KEYS = listOf("drm", "drmEnabled", "encrypted", "hasDrm", "protected")
private val DRM_SCHEME_KEYS = listOf("drmType", "keySystem", "drmSystem", "drmScheme")
private val LICENSE_URL_KEYS = listOf(
    "licenseUrl", "licenseURL", "license_url",
    "licenseKey", "license_key",
    "license", "licenseServer", "licenseServerUrl", "licenseServerURL",
    "widevineLicenseUrl", "widevineLicenseURL", "widevineUrl", "widevineURL",
    "drmLicenseUrl", "drmLicenseURL", "drmKey",
)
private val LICENSE_HEADER_KEYS = listOf("licenseHeaders", "drmHeaders", "keyRequestProperties")
private val NESTED_DRM_KEYS = listOf(
    "Drm", "drm", "License", "license", "Licenses", "licenses",
    "KeySystem", "keySystems", "drmInfo", "ContentProtection", "contentProtection",
)
