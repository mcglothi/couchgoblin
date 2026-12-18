package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.data.settings.HomeDesign
import com.edde746.plezy.data.settings.HomeLayout
import com.edde746.plezy.data.settings.StudioConflict
import com.edde746.plezy.presentation.theme.base16.Base16Bundled
import com.edde746.plezy.presentation.theme.base16.Base16Tokens
import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.settings.AppSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/** Paired, appearance-gated editing. The browser never receives media items or artwork URLs. */
internal class HomeStudioControl(private val control: AppControl) {
    private val device get() = control.app.graph.data.deviceSettings
    private val json get() = control.json
    private val gate = ControlGate.Settings(LockGate.SETTINGS_APPEARANCE)

    @Serializable
    private data class Draft(val revision: String, val layout: HomeLayout, val designs: List<HomeDesign>)

    fun routes() = listOf(
        ControlRoute("GET", "/home/studio", "Home layout, row choices and named designs", gate = gate) { read() },
        ControlRoute("POST", "/home/studio", "Apply a staged Home design", "{revision,layout,designs}", gate) { save(it) },
    )

    private suspend fun schemes() =
        (Base16Bundled.schemes + device.value(AppSettings.base16Installed)).distinctBy { it.id }

    private suspend fun read(): ControlResponse {
        val snapshot = device.homeSnapshot()
        val hubs = control.app.retainedHome()?.state?.value?.hubs.orEmpty()
        return ok(obj(
            "revision" to snapshot.revision(),
            "layout" to json.encodeToJsonElement(snapshot.layout),
            "designs" to json.encodeToJsonElement(snapshot.designs),
            "hubs" to hubs.map { obj("id" to it.id, "title" to it.title, "serverName" to it.serverName) },
            "themes" to schemes().map {
                val colors = Base16Tokens.of(it)
                fun hex(value: Long) = "#" + (value and 0xffffff).toString(16).padStart(6, '0')
                obj("id" to it.id, "name" to it.name, "accent" to hex(colors.accent),
                    "page" to hex(colors.page), "ink" to hex(colors.text), "panel" to hex(colors.panel2))
            },
        ))
    }

    private suspend fun save(body: JsonObject?): ControlResponse {
        val invalid = ControlResponse.error(400, "Invalid Home layout, row rule or design name")
        val conflict = ControlResponse.error(409, "Home changed on this device. Reload before applying.")
        val draft = try {
            json.decodeFromJsonElement<Draft>(body ?: return invalid)
        } catch (_: IllegalArgumentException) { return invalid }
        val current = device.homeSnapshot()
        if (draft.revision != current.revision()) return conflict
        val themes = schemes().mapTo(hashSetOf()) { it.id }
        fun valid(layout: HomeLayout): Boolean {
            val rows = layout.rows
            fun ids(values: Collection<String>) = values.size <= 500 && values.toSet().size == values.size &&
                values.all { it.isNotBlank() && it.length <= 1024 }
            return layout.posters in 75..150 && layout.landscape in 75..150 && layout.height in 50..150 &&
                (layout.theme == null || layout.theme in themes) &&
                ids(rows.order) && ids(rows.hidden) && ids(rows.rules.keys) && rows.rules.values.all {
                    it.scale in 75..150 && it.limit in 0..100 && it.sort in setOf("server", "title", "reverse") &&
                        it.filter in setOf("all", "unwatched", "inProgress")
                }
        }
        if (!valid(draft.layout) || draft.designs.size > 12 || draft.designs.any { it.name != it.name.trim() || !valid(it.layout) }) return invalid
        try {
            device.applyHomeLayout(current.layout, draft.layout, draft.designs, current.designs, draft.revision)
        } catch (_: StudioConflict) { return conflict }
        catch (_: IllegalArgumentException) { return invalid }
        return read()
    }
}
