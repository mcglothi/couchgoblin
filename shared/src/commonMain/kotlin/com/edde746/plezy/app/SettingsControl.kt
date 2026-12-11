package com.edde746.plezy.app

import kotlinx.serialization.json.jsonPrimitive

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.settings.AppSetting
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.SettingsSections
import com.edde746.plezy.settings.export.SettingsBackup
import com.edde746.plezy.settings.sync.RemoteDoc
import com.edde746.plezy.settings.sync.SyncDeviceClass
import com.edde746.plezy.settings.sync.SyncKeys
import com.edde746.plezy.settings.sync.decode
import com.edde746.plezy.settings.sync.encode
import com.edde746.plezy.settings.sync.gateEntry
import com.edde746.plezy.settings.sync.syncableGates
import com.edde746.plezy.strings.T
import com.edde746.plezy.presentation.settings.SettingsMetadataRegistry
import kotlinx.coroutines.flow.first
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Clock

/** Fork: exportable settings and their atomic SettingsBackup-backed remote API. */
internal class SettingsControl(private val control: AppControl) {
    private val app get() = control.app
    private val json get() = control.json
    private val backup: SettingsBackup get() = app.graph.data.settingsBackup

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/settings", "Every portable device setting and its current value", gate = ControlGate.Settings(null)) { ok(settings()) },
        ControlRoute("POST", "/settings/get", "Gets selected portable settings", "{keys:[...]}", ControlGate.Settings(null)) { get(it) },
        ControlRoute("POST", "/settings", "Sets one setting or an atomic group", "{key,value} | {values:{key:value,...}}", settingGate) { set(it) },
        ControlRoute("GET", "/settings/export", "Exports portable settings in settings-sync document format", gate = ControlGate.Settings(null)) { export() },
        ControlRoute("POST", "/settings/import", "Imports a settings-sync document", "{document}", importGate) { import(it) },
    )

    /** Fork: the gate and the handler read the body through this one function, so no body shape can split them. */
    private fun requestedValues(body: JsonObject?): Map<String, JsonElement>? = when {
        body?.string("key") != null && body["value"] != null && body["values"] == null -> linkedMapOf(body.string("key")!! to body["value"]!!)
        body?.get("values") is JsonObject && body["key"] == null && body["value"] == null -> LinkedHashMap(body["values"] as JsonObject)
        else -> null
    }

    /** Fails closed: a malformed body or an unknown key is still under "All of Settings". */
    private val settingGate = ControlGate.Dynamic("settings:<key>") { body ->
        val keys = requestedValues(body)?.keys
        ControlGate.All(listOf(ControlGate.Settings(null)) + keys.orEmpty().filter(::isControllable).map { ControlGate.Settings(SettingsSections.gate(it)) })
    }

    private val importGate = ControlGate.Dynamic("settings:import") { body ->
        val document = body?.get("document") as? JsonObject
        val prefs = document?.get("prefs") as? JsonObject
        if (prefs == null) ControlGate.Settings(null) else ControlGate.All(
            listOf(ControlGate.Settings(null)) + prefs.keys.filter(::isControllable).map { ControlGate.Settings(SettingsSections.gate(it)) },
        )
    }

    /** The portable settings file's entries, minus the remote-control and sync control-plane rows. */
    private val controllable: List<AppSetting<*>> by lazy {
        AppSettings.all.filter { it.key in backup.portableKeys() && isControllable(it.key) }
    }

    /** Fork: `/schema` shares exactly the same registry as the settings endpoints. */
    internal suspend fun schemaSettings(includeValues: Boolean): List<JsonObject> = controllable.map { setting ->
        val entry = settingJson(setting)
        if (includeValues) entry else JsonObject(entry.filterKeys { it != "value" })
    }

    private fun isControllable(key: String): Boolean =
        !key.startsWith("library_lock") && !key.startsWith("settings_sync") &&
            key !in setOf(AppSettings.remoteControl.key, AppSettings.remoteControlName.key)

    private suspend fun settings(keys: Collection<String> = controllable.map { it.key }): JsonObject = obj(
        "settings" to keys.mapNotNull { key -> controllable.firstOrNull { it.key == key }?.let { settingJson(it) } },
    )

    private suspend fun settingJson(untyped: AppSetting<*>): JsonObject {
        @Suppress("UNCHECKED_CAST") val setting = untyped as AppSetting<Any?>
        val value = app.graph.data.deviceSettings.observe(setting).first()
        val current = json.encodeToJsonElement(setting.serializer, value)
        val default = json.encodeToJsonElement(setting.serializer, setting.default)
        val metadata = SettingsMetadataRegistry.metadata(setting, controllable.indexOf(untyped))
        val fields = linkedMapOf<String, Any?>(
            "key" to setting.key,
            "title" to metadata.title,
            "description" to metadata.description,
            "type" to typeOf(setting),
            "control" to metadata.control,
            "value" to current,
            "default" to default,
            "section" to metadata.section,
            "order" to metadata.order,
            "gate" to ControlGate.Settings(SettingsSections.gate(setting.key)).describe(),
        )
        allowed(setting)?.let {
            fields["allowed"] = it
            fields["optionLabels"] = JsonObject(it.associate { element ->
                val option = element.jsonPrimitive.content
                option to JsonPrimitive(option.replace('_', ' ').replaceFirstChar(Char::uppercase))
            })
        }
        AppSettings.numericBounds(setting)?.let { bounds -> fields["min"] = bounds.start; fields["max"] = bounds.endInclusive }
        return obj(*fields.map { it.key to it.value }.toTypedArray())
    }

    /** Stable display grouping mirrors the TV page order; the key remains available as secondary web-page text. */
    private fun sectionTitle(key: String): String = when (SettingsSections.page(key)) {
        com.edde746.plezy.presentation.settings.SettingsPageId.GENERAL -> "General"
        com.edde746.plezy.presentation.settings.SettingsPageId.APPEARANCE -> "Appearance"
        com.edde746.plezy.presentation.settings.SettingsPageId.VIDEO_PLAYBACK -> "Video playback"
        com.edde746.plezy.presentation.settings.SettingsPageId.SUBTITLE_STYLING -> "Subtitle styling"
        else -> "General"
    }

    // These are the same localized strings used by the TV row. Older settings without a row-specific description
    // retain a readable generated title rather than exposing an implementation key as their primary label.
    private fun titleOf(key: String): String = when (key) {
        AppSettings.remoteControlPort.key -> T.settings.remoteControlPort
        else -> key.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    }

    private fun descriptionOf(key: String): String? = when (key) {
        AppSettings.remoteControlPort.key -> T.settings.remoteControlPortDescription
        else -> null
    }

    private fun typeOf(setting: AppSetting<*>): String = when {
        setting.default is Enum<*> || setting.serializer.descriptor.kind == SerialKind.ENUM -> "enum"
        setting.serializer.descriptor.kind == PrimitiveKind.BOOLEAN -> "bool"
        setting.serializer.descriptor.kind in setOf(PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG) -> "int"
        setting.serializer.descriptor.kind in setOf(PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE) -> "double"
        setting.serializer.descriptor.kind == StructureKind.LIST -> "stringList"
        setting.serializer.descriptor.kind == PrimitiveKind.STRING -> "string"
        else -> "json"
    }

    private fun allowed(setting: AppSetting<*>): JsonArray? = setting.serializer.descriptor.takeIf { it.kind == SerialKind.ENUM }?.let { descriptor ->
        JsonArray((0 until descriptor.elementsCount).map { JsonPrimitive(descriptor.getElementName(it)) })
    }

    private suspend fun get(body: JsonObject?): ControlResponse {
        val keys = body?.strings("keys") ?: return ControlResponse.error(400, "keys is required")
        val known = keys.filter { key -> controllable.any { it.key == key } }
        return ok(obj("settings" to settings(known)["settings"], "unknown" to keys.filterNot { it in known }))
    }

    private suspend fun set(body: JsonObject?): ControlResponse {
        val values = requestedValues(body) ?: return ControlResponse.error(400, "key and value, or values, is required")
        if (values.keys.any { key -> controllable.none { it.key == key } }) return ControlResponse.error(404, "Unknown setting")
        val entries = linkedMapOf<String, JsonObject>()
        for ((key, value) in values) entries[key] = backup.controlEntry(key, value) ?: return ControlResponse.error(400, "Bad setting value")
        if (!backup.controlEntriesAccepted(entries)) return ControlResponse.error(400, "Bad setting value")
        val result = backup.applyEntriesAccepted(entries, emptySet())
        if (result.keys.size != entries.size) return ControlResponse.error(400, "Bad setting value")
        return ok(settings(values.keys))
    }

    private suspend fun export(): ControlResponse {
        val now = Clock.System.now()
        val prefs = linkedMapOf<String, com.edde746.plezy.settings.sync.RemoteEntry>()
        for (setting in controllable) {
            @Suppress("UNCHECKED_CAST") val typed = setting as AppSetting<Any?>
            val value = json.encodeToJsonElement(typed.serializer, app.graph.data.deviceSettings.observe(typed).first())
            backup.controlEntry(typed.key, value)?.let { prefs[typed.key] = com.edde746.plezy.settings.sync.RemoteEntry(it, now) }
        }
        val gateValues = syncableGates(control.lockState().config.gates.filterKeys { !it.alwaysOn }.map { (gate, on) ->
            "${gate.name}=${if (on) "on" else "off"}"
        })
        if (gateValues.isNotEmpty()) prefs[SyncKeys.PIN_LOCK_GATES] = com.edde746.plezy.settings.sync.RemoteEntry(gateEntry(gateValues), now)
        val bytes = RemoteDoc(now, "remote", prefs).encode(SyncDeviceClass.DESKTOP)
        return ok(json.parseToJsonElement(bytes.decodeToString()).jsonObject)
    }

    private suspend fun import(body: JsonObject?): ControlResponse {
        val document = body?.get("document") ?: return ControlResponse.error(400, "document is required")
        val remote = try { RemoteDoc.decode(json.encodeToString(JsonElement.serializer(), document).encodeToByteArray()) }
        catch (_: Exception) { return ControlResponse.error(400, "Invalid settings sync document") }
        val skipped = linkedSetOf<String>()
        val writes = linkedMapOf<String, JsonObject>()
        val removes = linkedSetOf<String>()
        var gates: List<String>? = null
        for ((key, entry) in remote.prefs) {
            if (key == SyncKeys.PIN_LOCK_GATES) {
                gates = (entry.value?.get("value") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
                if (gates == null) skipped += key
            } else if (controllable.none { it.key == key }) {
                skipped += key
            } else if (entry.value == null) removes += key else writes[key] = entry.value
        }
        if (!backup.controlEntriesAccepted(writes)) return ControlResponse.error(400, "Invalid settings value")
        val applied = backup.applyEntriesAccepted(writes, removes)
        // Lock gates last, and only through the sync bridge: refused while the lock is closed, never an alwaysOn gate.
        gates?.let { if (!com.edde746.plezy.settings.sync.LibraryLockSyncGates(app.servers.libraryLocks).apply(syncableGates(it))) skipped += SyncKeys.PIN_LOCK_GATES }
        return ok(obj("applied" to applied.result.keysImported, "skipped" to skipped.toList()))
    }
}
