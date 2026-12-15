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
import com.edde746.plezy.presentation.navigation.SidebarLayout
import com.edde746.plezy.presentation.navigation.SidebarLayoutItem
import com.edde746.plezy.presentation.navigation.SidebarLayoutKind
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
        ControlRoute("GET", "/sidebar", "Unified sidebar layout") { sidebar() },
        ControlRoute("POST", "/sidebar", "Saves the unified sidebar layout", body = "{items,revision}", gate = ControlGate.Settings(LockGate.SETTINGS_APPEARANCE)) { setSidebar(it) },
        ControlRoute("POST", "/sidebar/reset", "Restores the default sidebar layout", gate = ControlGate.Settings(LockGate.SETTINGS_APPEARANCE)) { resetSidebar() },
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
            // Fork: YouTube sidebar destination.
            "youtube" -> pickRoot(TopLevelDestination.YOUTUBE)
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

    private suspend fun sidebar(): ControlResponse {
        val items = app.materializeSidebarLayout()
        val entries = app.resolveSidebarLayoutEntries(items)
        return ok(obj(
            "revision" to SidebarLayout.revision(items),
            "items" to JsonArray(entries.map { entry ->
                obj(
                    "id" to entry.state.id,
                    "kind" to entry.state.kind.name.lowercase(),
                    "title" to entry.title,
                    "subtitle" to entry.subtitle,
                    "visible" to entry.state.visible,
                    "available" to entry.available,
                    "unavailableReason" to entry.unavailableReason,
                    "movable" to entry.movable,
                    "hideable" to entry.hideable,
                )
            }),
            // Thin compatibility adapter for scripts that used the old shortcuts-only response.
            "pinned" to items.filter { it.kind == SidebarLayoutKind.SHORTCUT && it.visible }.mapNotNull { SidebarLayout.shortcut(it.id)?.name },
            "libraryPins" to items.filter { it.kind == SidebarLayoutKind.LIBRARY && it.visible }.mapNotNull { SidebarLayout.libraryKey(it.id) },
            "available" to SidebarShortcut.entries.map { shortcut ->
                obj("id" to shortcut.name, "title" to shortcut.name.lowercase().replace('_', ' '), "gate" to shortcut.gate?.name, "available" to (shortcut in app.availableSidebarShortcuts.value && shortcut.gate?.let { !control.app.servers.libraryLocks.snapshot().blocks(it) } != false))
            },
        ))
    }

    private suspend fun setSidebar(body: JsonObject?): ControlResponse {
        // One-release adapter for existing shortcut clients.
        body?.strings("pinned")?.let { ids ->
            if (ids.any { SidebarShortcut.fromId(it) == null } || ids.distinct().size != ids.size) return ControlResponse.error(400, "Invalid shortcut id")
            val current = app.materializeSidebarLayout()
            val requested = ids.mapNotNull(SidebarShortcut::fromId).map(SidebarLayout::shortcutId)
            val changed = current.map { item ->
                if (item.kind == SidebarLayoutKind.SHORTCUT) item.copy(visible = item.id in requested) else item
            }
            app.setSidebarLayout(SidebarLayout.reorder(changed, requested))?.let { return ControlResponse.error(400, it) }
            return sidebar()
        }
        val request = body ?: return ControlResponse.error(400, "items is required")
        val supplied = request["items"] as? JsonArray ?: return ControlResponse.error(400, "items is required")
        val current = app.materializeSidebarLayout()
        val revision = (request["revision"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
            ?: return ControlResponse.error(400, "revision is required")
        if (revision != SidebarLayout.revision(current)) return ControlResponse.error(409, "Sidebar layout changed; reload and try again")
        val ids = supplied.map { (it as? JsonObject)?.string("id") ?: return ControlResponse.error(400, "Each item needs an id") }
        if (ids.distinct().size != ids.size) return ControlResponse.error(400, "Duplicate sidebar item")
        val currentById = current.associateBy { it.id }
        if (ids.any { it !in currentById }) return ControlResponse.error(400, "Unknown sidebar item")
        val requested = supplied.map { raw ->
            val item = raw as JsonObject
            val existing = currentById.getValue(item.string("id")!!)
            val visible = item.bool("visible") ?: return ControlResponse.error(400, "Each item needs visible")
            existing.copy(visible = visible)
        }
        // Never lose an offline item if a stale UI did not render it.
        val merged = requested + current.filterNot { prior -> requested.any { it.id == prior.id } }
        app.setSidebarLayout(merged)?.let { return ControlResponse.error(400, it) }
        return sidebar()
    }

    private suspend fun resetSidebar(): ControlResponse {
        val current = app.materializeSidebarLayout()
        val orderedIds = SidebarLayout.destinationIds +
            current.filter { it.kind == SidebarLayoutKind.LIBRARY }.map { it.id } +
            current.filter { it.kind == SidebarLayoutKind.SHORTCUT }.map { it.id }
        val defaults = SidebarLayout.reorder(current, orderedIds).map { item ->
            item.copy(visible = item.kind != SidebarLayoutKind.SHORTCUT || item.id == SidebarLayout.SETTINGS)
        }
        app.setSidebarLayout(defaults)?.let { return ControlResponse.error(400, it) }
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
        val id = SidebarLayout.shortcutId(shortcut)
        val current = app.materializeSidebarLayout()
        app.setSidebarLayout(current.map { item -> if (item.id == id) item.copy(visible = pin) else item })?.let { return ControlResponse.error(400, it) }
        return sidebar()
    }

    private fun routeGate(route: Route): ControlGate = when (val lock = routeLock(route)) {
        is RouteLock.Settings -> ControlGate.Settings(lock.section)
        is RouteLock.Feature -> ControlGate.Feature(lock.gate)
        null -> ControlGate.None
    }

}
