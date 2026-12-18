package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.data.settings.ViewPreferences
import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.settings.AppSettings
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

internal class ViewsControl(private val control: AppControl) {
    private val app get() = control.app
    private val device get() = app.graph.data.deviceSettings
    private val gate = ControlGate.All(listOf(ControlGate.Settings(LockGate.SETTINGS_APPEARANCE),
        ControlGate.Settings(LockGate.SETTINGS_PLAYBACK)))

    private suspend fun read(): ControlResponse {
        val views = device.value(AppSettings.views)
        val libraries = app.sidebarLibraryChoices.value
        return ok(obj("revision" to views.revision(), "views" to control.json.encodeToJsonElement(views),
            "libraries" to libraries.map { obj("id" to it.globalKey, "title" to it.title, "serverName" to it.serverName) }))
    }

    fun routes() = listOf(
        ControlRoute("GET", "/views", "Library overrides, detail sections and player controls", gate = gate) { read() },
        ControlRoute("POST", "/views", "Save view preferences", "{revision,views}", gate) { body ->
            val next = body?.get("views")?.let {
                try { control.json.decodeFromJsonElement<ViewPreferences>(it) } catch (_: IllegalArgumentException) { null }
            }
            if (next == null || !next.valid()) ControlResponse.error(400, "Invalid view preferences")
            else {
                var conflict = false
                device.update(AppSettings.views) { current ->
                    conflict = current.revision() != body.string("revision")
                    if (conflict) current else next
                }
                if (conflict) ControlResponse.error(409, "Views changed on this device. Reload before applying.") else read()
            }
        },
    )
}
