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
