package com.edde746.plezy.app

import com.edde746.plezy.presentation.navigation.SidebarShortcut
import com.edde746.plezy.presentation.settings.SettingsPageId
import com.edde746.plezy.servers.LockGate

/** Fork: machine-readable API discovery, sourced from the route table and the actual settings/lock registries. */
internal class SchemaControl(
    private val control: AppControl,
    private val settings: SettingsControl,
    private val allRoutes: () -> List<ControlRoute>,
) {
    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/schema", "Every endpoint, setting, lock gate, service and navigable screen") {
            val state = control.lockState()
            ok(obj(
                "version" to 2,
                "endpoints" to allRoutes().map { route -> obj(
                    "method" to route.method, "path" to route.path, "summary" to route.summary,
                    "body" to route.body, "gate" to route.gate.describe(),
                ) },
                "settings" to settings.schemaSettings(!state.blocksSettings(null)),
                "gates" to LockGate.entries.map { gate -> obj(
                    "name" to gate.name, "on" to state.config.gateOn(gate), "alwaysOn" to gate.alwaysOn,
                    "defaultOn" to gate.defaultOn, "section" to gate.section,
                ) },
                "services" to services(),
                "screens" to (listOf("back", "home", "libraries", "live_tv", "downloads", "explore", "search", "settings", "requests", "calendar", "media_manager", "server_health", "settings_page", "library", "item") + SettingsPageId.entries.map { it.name }),
                "sidebarShortcuts" to SidebarShortcut.entries.map { it.name },
            ))
        },
    )

    private fun services() = com.edde746.plezy.arr.ArrService.entries.map { service ->
        obj("id" to service.id, "title" to service.title, "kind" to "arr", "credentials" to "api_key")
    } + listOf(obj("id" to "seerr", "title" to "Seerr", "kind" to "seerr", "credentials" to "api_key")) +
        com.edde746.plezy.monitoring.MonitorService.entries.map { service ->
            val credentials = when (service.credentials) {
                com.edde746.plezy.monitoring.ServiceCredentials.API_KEY -> "api_key"
                com.edde746.plezy.monitoring.ServiceCredentials.USER_PASSWORD -> "user_password"
                com.edde746.plezy.monitoring.ServiceCredentials.PASSWORD_ONLY -> "password_only"
            }
            obj("id" to service.id, "title" to service.title, "kind" to if (service == com.edde746.plezy.monitoring.MonitorService.TAUTULLI) "stats" else "download", "credentials" to credentials)
        }
}
