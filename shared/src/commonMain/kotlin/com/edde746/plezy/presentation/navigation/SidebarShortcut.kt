package com.edde746.plezy.presentation.navigation

import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.servers.LibraryLockState

/** Fork: optional routes a viewer may pin below the app's primary destinations. */
enum class SidebarShortcut(val route: Route, val gate: LockGate?) {
    CALENDAR(Route.Calendar, LockGate.CALENDAR),
    MEDIA_MANAGER(Route.Arr(), LockGate.MEDIA_MANAGER),
    REQUESTS(Route.SeerrRequests, null),
    SERVER_HEALTH(Route.ServerHealth, null),
    ;

    companion object {
        fun fromId(id: String): SidebarShortcut? = entries.firstOrNull { it.name == id }
    }
}

/** Fork: stored ids keep their order, discard removed/unknown routes, then respect service and PIN availability. */
fun pinnedSidebarShortcuts(ids: List<String>, available: Set<SidebarShortcut>, lock: LibraryLockState): List<SidebarShortcut> =
    ids.mapNotNull(SidebarShortcut::fromId).distinct().filter { shortcut ->
        shortcut in available && shortcut.gate?.let(lock::blocks) != true
    }

/** Moves [key] one (or more) places without dropping an unknown/offline stored pin. */
fun moveSidebarPin(keys: List<String>, key: String, delta: Int): List<String> {
    val from = keys.indexOf(key)
    if (from < 0) return keys
    val to = (from + delta).coerceIn(0, keys.lastIndex)
    if (from == to) return keys
    return keys.toMutableList().also { it.add(to, it.removeAt(from)) }
}

/**
 * Applies an agent supplied ordering to saved sidebar pins. Keys that are no longer available are deliberately kept,
 * so temporarily offline libraries round-trip through sync and can reappear in their old place.
 */
fun reorderSidebarPins(keys: List<String>, order: List<String>): List<String> {
    val known = keys.distinct()
    val requested = order.distinct().filter { it in known }
    return requested + known.filterNot { it in requested }
}
