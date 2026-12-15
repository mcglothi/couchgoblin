package com.edde746.plezy.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Fork: only catalog identities can collapse cards; editions deliberately share their title's identity. */
fun MediaItem.copyIdentityKeys(): Set<String> {
    if (kind != MediaKind.MOVIE && kind != MediaKind.EPISODE) return emptySet()
    val guids = listOfNotNull(guid) + (raw?.get("Guid") as? JsonArray).orEmpty().mapNotNull {
        ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.content
    }
    val ids = ExternalIds.fromGuids(guids.map { kotlinx.serialization.json.buildJsonObject { put("id", JsonPrimitive(it)) } })
        .fillFrom(ExternalIds.fromLegacyPlexGuid(guid))
        .fillFrom(ExternalIds.fromJellyfinProviderIds(raw?.get("ProviderIds") as? JsonObject ?: JsonObject(emptyMap())))
    return buildSet {
        for (value in guids) {
            val normalized = value.trim().substringBefore('?').lowercase()
            if (normalized.startsWith("plex://") && normalized.substringAfter("plex://").isNotBlank()) add("${kind.id}:$normalized")
        }
        ids.imdb?.takeIf { it.isNotBlank() }?.let { add("${kind.id}:imdb://${it.lowercase()}") }
        ids.tmdb?.takeIf { it > 0 }?.let { add("${kind.id}:tmdb://$it") }
        ids.tvdb?.takeIf { it > 0 }?.let { add("${kind.id}:tvdb://$it") }
    }
}

/** Fork: union all overlapping identities, including bridge records, retaining the first card's position. */
fun duplicateCopyGroups(items: List<MediaItem>): List<List<MediaItem>> {
    val parents = IntArray(items.size) { it }
    fun root(i: Int): Int { var n = i; while (parents[n] != n) { parents[n] = parents[parents[n]]; n = parents[n] }; return n }
    val owners = HashMap<String, Int>()
    items.forEachIndexed { index, item ->
        for (key in item.copyIdentityKeys()) {
            val previous = owners.getOrPut(key) { index }.takeIf { it != index } ?: continue
            val a = root(previous); val b = root(index)
            parents[maxOf(a, b)] = minOf(a, b)
        }
    }
    val groups = LinkedHashMap<Int, MutableList<MediaItem>>()
    items.forEachIndexed { index, item -> groups.getOrPut(root(index)) { mutableListOf() }.add(item) }
    return groups.values.toList()
}

/** Fork: bounded, profile-scoped index of copies already seen in browse responses; no extra browse requests. */
class DuplicateCopies {
    private val recent = LinkedHashMap<String, MediaItem>()
    fun clear() = recent.clear()
    fun merge(items: List<MediaItem>, enabled: Boolean = true): List<MediaItem> {
        if (!enabled) return items
        for (item in items) {
            recent.remove(item.globalKey)
            recent[item.globalKey] = item
        }
        while (recent.size > 1500) recent.remove(recent.keys.first())
        return duplicateCopyGroups(items).map { it.first() }
    }
    fun copiesOf(item: MediaItem): List<MediaItem> = duplicateCopyGroups(recent.values.filter { it.globalKey != item.globalKey } + item)
        .firstOrNull { group -> group.any { it.globalKey == item.globalKey } }.orEmpty()
}
