package com.edde746.plezy.presentation.navigation

import kotlinx.serialization.Serializable

/** The one device setting which owns the sidebar's order and user visibility choices. */
@Serializable
data class SidebarLayoutItem(
    val id: String,
    val kind: SidebarLayoutKind,
    val visible: Boolean,
)

@Serializable
enum class SidebarLayoutKind { DESTINATION, LIBRARY, SHORTCUT }

/** A resolved item is deliberately separate from persistence: availability is runtime state, never a destructive edit. */
data class SidebarLayoutEntry(
    val state: SidebarLayoutItem,
    val title: String,
    val subtitle: String? = null,
    val available: Boolean = true,
    val unavailableReason: String? = null,
    val movable: Boolean = true,
    val hideable: Boolean = true,
)

object SidebarLayout {
    const val SEARCH = "dest:search"
    const val HOME = "dest:home"
    const val LIBRARIES = "dest:libraries"
    const val LIVE_TV = "dest:live_tv"
    const val DOWNLOADS = "dest:downloads"
    const val EXPLORE = "dest:explore"
    // Fork: persisted alongside other sidebar destinations.
    const val FREE_PLEX = "dest:free_plex"
    /** Fork: optional YouTube sidebar destination (default off). */
    const val YOUTUBE = "dest:youtube"
    const val SETTINGS = "dest:settings"

    val destinationIds = listOf(SEARCH, HOME, LIBRARIES, LIVE_TV, DOWNLOADS, EXPLORE, FREE_PLEX, YOUTUBE, SETTINGS)
    val contentIds = setOf(SEARCH, HOME, LIBRARIES, LIVE_TV, DOWNLOADS, EXPLORE, FREE_PLEX, YOUTUBE)

    fun libraryId(globalKey: String) = "library:$globalKey"
    fun libraryKey(id: String): String? = id.removePrefix("library:").takeIf { id.startsWith("library:") }
    fun shortcutId(shortcut: SidebarShortcut) = "shortcut:${shortcut.name}"
    fun shortcut(id: String): SidebarShortcut? = id.removePrefix("shortcut:").takeIf { id.startsWith("shortcut:") }?.let(SidebarShortcut::fromId)

    /** Today's core order, followed by libraries and optional routes. */
    fun legacy(
        libraryKeys: List<String>,
        shortcutIds: List<String>,
        showExplore: Boolean,
        showDownloads: Boolean,
        mediaManager: Boolean,
        showYouTube: Boolean = false,
    ): List<SidebarLayoutItem> = buildList {
        add(SidebarLayoutItem(SEARCH, SidebarLayoutKind.DESTINATION, true))
        add(SidebarLayoutItem(HOME, SidebarLayoutKind.DESTINATION, true))
        add(SidebarLayoutItem(LIBRARIES, SidebarLayoutKind.DESTINATION, true))
        libraryKeys.distinct().forEach { add(SidebarLayoutItem(libraryId(it), SidebarLayoutKind.LIBRARY, true)) }
        add(SidebarLayoutItem(LIVE_TV, SidebarLayoutKind.DESTINATION, true))
        add(SidebarLayoutItem(DOWNLOADS, SidebarLayoutKind.DESTINATION, showDownloads))
        add(SidebarLayoutItem(EXPLORE, SidebarLayoutKind.DESTINATION, showExplore))
        add(SidebarLayoutItem(FREE_PLEX, SidebarLayoutKind.DESTINATION, true))
        // Fork: YouTube destination defaults to hidden until enabled.
        add(SidebarLayoutItem(YOUTUBE, SidebarLayoutKind.DESTINATION, showYouTube))
        add(SidebarLayoutItem(SETTINGS, SidebarLayoutKind.DESTINATION, true))
        shortcutIds.distinct().mapNotNull(SidebarShortcut::fromId).forEach { shortcut ->
            add(SidebarLayoutItem(shortcutId(shortcut), SidebarLayoutKind.SHORTCUT, shortcut != SidebarShortcut.MEDIA_MANAGER || mediaManager))
        }
        // A previously unpinned optional item must remain manageable once its service is available.
        SidebarShortcut.entries.filter { shortcut -> shortcutIds.none { stored -> stored == shortcut.name } }.forEach { shortcut ->
            add(SidebarLayoutItem(shortcutId(shortcut), SidebarLayoutKind.SHORTCUT, false))
        }
    }

    /** Adds newly discovered things without changing saved choices or discarding offline entries. */
    fun merge(saved: List<SidebarLayoutItem>, defaults: List<SidebarLayoutItem>): List<SidebarLayoutItem> {
        val unique = saved.distinctBy { it.id }.toMutableList()
        defaults.filter { candidate -> unique.none { it.id == candidate.id } }.forEach(unique::add)
        return unique.map { item -> if (item.id == SETTINGS) item.copy(visible = true) else item }
    }

    fun revision(items: List<SidebarLayoutItem>): Long = items.fold(17L) { value, item ->
        31L * value + item.id.hashCode() + 31L * item.kind.ordinal + if (item.visible) 1 else 0
    }

    fun valid(items: List<SidebarLayoutItem>): String? = when {
        items.map { it.id }.distinct().size != items.size -> "Duplicate sidebar item"
        items.any { it.id == SETTINGS && !it.visible } -> "Settings must remain visible"
        items.none { it.visible && it.id in contentIds } -> "At least one content destination must remain visible"
        else -> null
    }

    fun move(items: List<SidebarLayoutItem>, id: String, delta: Int): List<SidebarLayoutItem> {
        val from = items.indexOfFirst { it.id == id }
        if (from < 0) return items
        val to = (from + delta).coerceIn(0, items.lastIndex)
        return if (to == from) items else items.toMutableList().also { it.add(to, it.removeAt(from)) }
    }

    fun reorder(items: List<SidebarLayoutItem>, ids: List<String>): List<SidebarLayoutItem> {
        val requested = ids.distinct().mapNotNull { wanted -> items.firstOrNull { it.id == wanted } }
        return requested + items.filterNot { item -> requested.any { it.id == item.id } }
    }

    /** Reorders one kind in place, retaining every other sidebar entry at its current position. */
    fun reorderKind(items: List<SidebarLayoutItem>, kind: SidebarLayoutKind, ids: List<String>): List<SidebarLayoutItem> {
        val ofKind = items.filter { it.kind == kind }
        val requested = ids.distinct().mapNotNull { wanted -> ofKind.firstOrNull { it.id == wanted } }
        val ordered = requested + ofKind.filterNot { item -> requested.any { it.id == item.id } }
        val iterator = ordered.iterator()
        return items.map { item -> if (item.kind == kind) iterator.next() else item }
    }
}
