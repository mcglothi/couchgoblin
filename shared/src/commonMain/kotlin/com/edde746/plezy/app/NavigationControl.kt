package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.servers.LockGate
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.navigation.routeName
import com.edde746.plezy.presentation.navigation.blocksRoute
import com.edde746.plezy.presentation.navigation.routeLock
import com.edde746.plezy.presentation.navigation.RouteLock
import com.edde746.plezy.presentation.navigation.SidebarShortcut
import com.edde746.plezy.presentation.settings.SettingsPageId
import com.edde746.plezy.settings.AppSettings

/**
 * Fork: navigation and UI: open any screen (lock-checked, never prompting), sidebar shortcuts.
 * Owner: job B.
 */
internal class NavigationControl(private val control: AppControl) {
    private val app get() = control.app
    private val json get() = control.json

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("POST", "/navigate", "Opens a screen", body = "{to}") { navigate(it) },
        ControlRoute("GET", "/sidebar", "Pinned and available sidebar shortcuts") { sidebar() },
        ControlRoute("POST", "/sidebar", "Sets the ordered sidebar shortcut ids", body = "{pinned}", gate = ControlGate.Settings(LockGate.SETTINGS_APPEARANCE)) { setSidebar(it) },
        ControlRoute("POST", "/sidebar/pins", "Reorders pinned sidebar libraries", body = "{order}", gate = ControlGate.Settings(LockGate.SETTINGS_APPEARANCE)) { reorderLibraryPins(it) },
        ControlRoute("POST", "/sidebar/pin", "Pins one sidebar shortcut", body = "{id}", gate = ControlGate.Settings(LockGate.SETTINGS_APPEARANCE)) { changePin(it, true) },
        ControlRoute("POST", "/sidebar/unpin", "Unpins one sidebar shortcut", body = "{id}", gate = ControlGate.Settings(LockGate.SETTINGS_APPEARANCE)) { changePin(it, false) },
    )
    private suspend fun navigate(body: JsonObject?): ControlResponse {
        val navigator = app.navigator
        val to = body?.string("to") ?: return ControlResponse.error(400, "to is required")
        val route = when (to) {
            "home" -> Route.Home
            "libraries" -> Route.Libraries
            "live_tv" -> Route.LiveTv
            "downloads" -> Route.Downloads
            "explore" -> Route.Explore
            "search" -> Route.Search
            "settings" -> Route.Settings
            "requests" -> Route.SeerrRequests
            "calendar" -> Route.Calendar
            "media_manager" -> Route.Arr(if (body.string("tab")?.equals("connections", true) == true) com.edde746.plezy.presentation.navigation.ArrTab.CONNECTIONS else com.edde746.plezy.presentation.navigation.ArrTab.ACTIVITY)
            "server_health" -> Route.ServerHealth
            "settings_page" -> body.string("page")?.let { raw -> SettingsPageId.entries.firstOrNull { it.name == raw }?.let { Route.SettingsPage(it) } } ?: return ControlResponse.error(400, "Unknown settings page")
            "library" -> Route.Libraries
            "item" -> body.string("key")?.let { key -> com.edde746.plezy.model.parseGlobalKey(key)?.let { (server, id) -> Route.MediaDetail(server, id) } } ?: return ControlResponse.error(400, "Invalid item key")
            "back" -> null
            else -> return ControlResponse.error(400, "Unknown destination")
        }
        if (route != null && control.lockState().blocksRoute(route)) return forbidden(routeGate(route))
        if (route is Route.MediaDetail) {
            // Fork: an item's own library may be "Requires PIN": out of sight while locked, as POST /item treats it.
            val found = try { app.servers.manager.client(route.serverId)?.fetchItem(route.itemId) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            if (found == null || com.edde746.plezy.presentation.navigation.excludedFromPlay(found.libraryGlobalKey, emptySet(), control.lockState().lockedOutKeys)) {
                return ControlResponse.error(404, "Item not found")
            }
        }
        if (to == "library") {
            val key = body.string("key") ?: return ControlResponse.error(400, "key is required")
            if (key in control.lockState().lockedOutKeys) return ControlResponse.error(404, "Library not found")
            navigator.pick(TopLevelDestination.LIBRARIES)
            app.pickLibrary(key)
        } else when (to) {
            "back" -> navigator.back()
            "home" -> pickRoot(TopLevelDestination.HOME)
            "libraries" -> pickRoot(TopLevelDestination.LIBRARIES)
            "live_tv" -> pickRoot(TopLevelDestination.LIVE_TV)
            "downloads" -> pickRoot(TopLevelDestination.DOWNLOADS)
            "explore" -> pickRoot(TopLevelDestination.EXPLORE)
            "search" -> pickRoot(TopLevelDestination.SEARCH)
            else -> navigator.navigate(requireNotNull(route))
        }
        return ok(obj("screen" to routeName(navigator.current)))
    }

    /** Fork: a destination's root, not the stack it kept: the UI's second press, so "home" lands on Home. */
    private fun pickRoot(destination: TopLevelDestination) {
        val navigator = app.navigator
        navigator.pick(destination)
        if (navigator.current != destination.route) navigator.pick(destination)
    }

    private suspend fun sidebar(): ControlResponse = ok(obj(
        "pinned" to app.pinnedShortcuts.value.map { it.name },
        "libraryPins" to app.graph.data.deviceSettings.value(AppSettings.sidebarLibraryPins),
        "available" to SidebarShortcut.entries.map { shortcut ->
            obj("id" to shortcut.name, "title" to shortcut.name.lowercase().replace('_', ' '), "gate" to shortcut.gate?.name, "available" to (shortcut in app.availableSidebarShortcuts.value && shortcut.gate?.let { !control.app.servers.libraryLocks.snapshot().blocks(it) } != false))
        },
    ))

    private suspend fun setSidebar(body: JsonObject?): ControlResponse {
        val ids = body?.strings("pinned") ?: return ControlResponse.error(400, "pinned is required")
        if (ids.any { SidebarShortcut.fromId(it) == null } || ids.distinct().size != ids.size) return ControlResponse.error(400, "Invalid shortcut id")
        app.graph.data.deviceSettings.set(AppSettings.sidebarShortcuts, ids)
        return sidebar()
    }

    private suspend fun reorderLibraryPins(body: JsonObject?): ControlResponse {
        val order = body?.strings("order") ?: return ControlResponse.error(400, "order is required")
        if (order.distinct().size != order.size) return ControlResponse.error(400, "Duplicate library key")
        val saved = app.graph.data.deviceSettings.value(AppSettings.sidebarLibraryPins)
        val known = saved + app.sidebarLibraryChoices.value.map { it.globalKey }
        if (order.any { it !in known }) return ControlResponse.error(400, "Unknown library key")
        val next = app.reorderSidebarLibraryPins(order)
        return ok(obj("order" to next))
    }

    private suspend fun changePin(body: JsonObject?, pin: Boolean): ControlResponse {
        val shortcut = body?.string("id")?.let(SidebarShortcut::fromId) ?: return ControlResponse.error(400, "Unknown shortcut")
        val current = app.sidebarShortcutIds.value
        app.graph.data.deviceSettings.set(AppSettings.sidebarShortcuts, if (pin) current.filterNot { it == shortcut.name } + shortcut.name else current.filterNot { it == shortcut.name })
        return sidebar()
    }

    private fun routeGate(route: Route): ControlGate = when (val lock = routeLock(route)) {
        is RouteLock.Settings -> ControlGate.Settings(lock.section)
        is RouteLock.Feature -> ControlGate.Feature(lock.gate)
        null -> ControlGate.None
    }

}
