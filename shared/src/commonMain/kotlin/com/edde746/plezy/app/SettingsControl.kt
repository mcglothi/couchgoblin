package com.edde746.plezy.app

import com.edde746.plezy.catalog.seerr.StreamingServices
import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.presentation.navigation.SidebarShortcut
import com.edde746.plezy.presentation.settings.SettingsMetadataRegistry
import com.edde746.plezy.presentation.settings.WebSettingOption
import com.edde746.plezy.presentation.theme.base16.Base16Bundled
import com.edde746.plezy.presentation.theme.base16.Base16Scheme
import com.edde746.plezy.settings.AppLocale
import com.edde746.plezy.settings.AppSetting
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.EnumValuesSerializer
import com.edde746.plezy.settings.SettingsSections
import com.edde746.plezy.settings.VideoFitIndexSerializer
import com.edde746.plezy.settings.export.SettingsBackup
import com.edde746.plezy.settings.sync.RemoteDoc
import com.edde746.plezy.settings.sync.SyncDeviceClass
import com.edde746.plezy.settings.sync.SyncKeys
import com.edde746.plezy.settings.sync.decode
import com.edde746.plezy.settings.sync.encode
import com.edde746.plezy.settings.sync.gateEntry
import com.edde746.plezy.settings.sync.syncableGates
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock

/** Fork: exportable settings and their atomic SettingsBackup-backed remote API. */
internal class SettingsControl(private val control: AppControl) {
    private val app get() = control.app
    private val json get() = control.json
    private val backup: SettingsBackup get() = app.graph.data.settingsBackup

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/settings/pins", "Quick settings keys", gate = ControlGate.Settings(null)) { pins() },
        ControlRoute("POST", "/settings/pins", "Pin or unpin one setting", "{key,pinned}", settingGate) { body ->
            val key = body?.string("key")
            val pinned = body?.bool("pinned")
            if (key == null || key !in controllableByKey || pinned == null || key == "surface_card_sizes") {
                ControlResponse.error(400, "Expected a portable setting key and pinned flag")
            } else if (control.lockState().blocksSettings(SettingsSections.gate(key))) {
                forbidden(ControlGate.Settings(SettingsSections.gate(key)))
            } else {
                app.graph.data.deviceSettings.update(AppSettings.quickPins) { if (pinned) (it + key).distinct() else it - key }
                pins()
            }
        },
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

    /** The portable settings file's entries, minus control-plane, internal, and dedicated-editor rows. */
    private val controllable: List<AppSetting<*>> by lazy {
        AppSettings.all.filter { it.key in backup.portableKeys() && isControllable(it.key) }
    }

    private val controllableByKey: Map<String, AppSetting<*>> by lazy {
        controllable.associateBy { it.key }
    }

    private val controllableIndex: Map<String, Int> by lazy {
        controllable.withIndex().associate { (index, setting) -> setting.key to index }
    }

    /** Fork: `/schema` shares exactly the same registry as the settings endpoints. */
    internal suspend fun schemaSettings(includeValues: Boolean): List<JsonObject> {
        if (!includeValues) {
            return controllable.map { setting ->
                settingJson(
                    untyped = setting,
                    value = null,
                    includeValue = false,
                    installedSchemes = emptyList(),
                    lockedOutKeys = emptySet(),
                    includeDynamicLibraries = false,
                )
            }
        }
        return readSettingsJson(controllable)
    }

    private suspend fun pins() = ok(obj("keys" to app.graph.data.deviceSettings.value(AppSettings.quickPins)))

    private fun isControllable(key: String): Boolean =
        !key.startsWith("library_lock") && !key.startsWith("settings_sync") && key !in HIDDEN_KEYS

    private suspend fun settings(keys: Collection<String> = controllable.map { it.key }): JsonObject {
        val targets = keys.mapNotNull { controllableByKey[it] }
        return obj("settings" to readSettingsJson(targets))
    }

    /** Single-read batch serialization: reads all requested settings (plus installed Base16 schemes if needed) in one DB query. */
    private suspend fun readSettingsJson(targets: List<AppSetting<*>>): List<JsonObject> {
        if (targets.isEmpty()) return emptyList()
        val needsInstalledSchemes = targets.any { it.key == AppSettings.base16Scheme.key }
        val needsLibraries = targets.any { it.key.startsWith(TRACKER_FILTER_IDS_PREFIX) }
        val queryList = if (needsInstalledSchemes) targets + AppSettings.base16Installed else targets
        val values = app.graph.data.deviceSettings.values(queryList)
        @Suppress("UNCHECKED_CAST")
        val installedSchemes = if (needsInstalledSchemes) {
            (values.lastOrNull() as? List<Base16Scheme>).orEmpty()
        } else {
            emptyList()
        }
        val lockedOutKeys = if (needsLibraries) control.lockState().lockedOutKeys else emptySet()
        return targets.mapIndexed { index, setting ->
            settingJson(
                untyped = setting,
                value = values[index],
                includeValue = true,
                installedSchemes = installedSchemes,
                lockedOutKeys = lockedOutKeys,
                includeDynamicLibraries = true,
            )
        }
    }

    private fun settingJson(
        untyped: AppSetting<*>,
        value: Any?,
        includeValue: Boolean,
        installedSchemes: List<Base16Scheme>,
        lockedOutKeys: Set<String>,
        includeDynamicLibraries: Boolean,
    ): JsonObject {
        @Suppress("UNCHECKED_CAST") val setting = untyped as AppSetting<Any?>
        val default = json.encodeToJsonElement(setting.serializer, setting.default)
        val metadata = SettingsMetadataRegistry.metadata(setting, controllableIndex[setting.key] ?: 0)
        val fields = linkedMapOf<String, Any?>(
            "key" to setting.key,
            "title" to metadata.title,
            "description" to metadata.description,
            "type" to typeOf(setting),
            "control" to metadata.control,
            "default" to default,
            "section" to metadata.section,
            "order" to metadata.order,
            "gate" to ControlGate.Settings(SettingsSections.gate(setting.key)).describe(),
            "nullable" to metadata.nullable,
        )
        if (includeValue) {
            fields["value"] = json.encodeToJsonElement(setting.serializer, value)
        }
        metadata.nullLabel?.let { fields["nullLabel"] = it }
        metadata.step?.let { fields["step"] = it }

        val options = optionsFor(setting, value, installedSchemes, lockedOutKeys, includeDynamicLibraries)
        if (options != null) {
            if (metadata.control == "select") {
                fields["allowed"] = JsonArray(options.map { it.value })
            }
            fields["optionLabels"] = JsonObject(options.associate { opt ->
                opt.value.jsonPrimitive.content to JsonPrimitive(opt.label)
            })
            if (metadata.control in setOf("select", "checklist", "orderedChecklist")) {
                fields["options"] = JsonArray(options.map { opt ->
                    val entry = linkedMapOf<String, Any?>(
                        "id" to opt.value,
                        "label" to opt.label,
                    )
                    opt.subtitle?.let { entry["subtitle"] = it }
                    if (opt.unavailable) entry["unavailable"] = true
                    obj(*entry.map { it.key to it.value }.toTypedArray())
                })
            }
        }
        if (metadata.control == "range" || metadata.control == "number") {
            AppSettings.numericBounds(setting)?.let { bounds ->
                fields["min"] = bounds.start
                fields["max"] = bounds.endInclusive
            }
        }
        return obj(*fields.map { it.key to it.value }.toTypedArray())
    }

    private fun optionsFor(
        setting: AppSetting<*>,
        currentValue: Any?,
        installedSchemes: List<Base16Scheme>,
        lockedOutKeys: Set<String>,
        includeDynamicLibraries: Boolean,
    ): List<WebSettingOption>? {
        val key = setting.key
        if (key == AppSettings.base16Scheme.key) {
            val combined = LinkedHashMap<String, String>()
            Base16Bundled.schemes.forEach { combined[it.id] = it.name }
            installedSchemes.forEach { if (it.id !in combined) combined[it.id] = it.name }
            return combined.map { (id, name) -> WebSettingOption(JsonPrimitive(id), name) }
        }
        if (key.startsWith(TRACKER_FILTER_IDS_PREFIX)) {
            if (!includeDynamicLibraries) return emptyList()
            val libraries = app.servers.libraries.state.value.libraries.filterNot { it.globalKey in lockedOutKeys }
            val byKey = libraries.associateBy { it.globalKey }
            val result = libraries.map { library ->
                WebSettingOption(
                    value = JsonPrimitive(library.globalKey),
                    label = library.title,
                    subtitle = library.serverName,
                )
            }.toMutableList()
            val stored = (currentValue as? List<*>).orEmpty().filterIsInstance<String>()
            for (storedKey in stored) {
                if (storedKey !in byKey && storedKey !in lockedOutKeys) {
                    result += WebSettingOption(
                        value = JsonPrimitive(storedKey),
                        label = "Unavailable library",
                        subtitle = "Offline or removed",
                        unavailable = true,
                    )
                }
            }
            return result
        }
        return SettingsMetadataRegistry.staticOptions(setting)
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun typeOf(setting: AppSetting<*>): String {
        val descriptor = setting.serializer.descriptor
        return when {
            setting.serializer === VideoFitIndexSerializer -> "int"
            setting.serializer is EnumValuesSerializer || setting.default is Enum<*> || descriptor.kind == SerialKind.ENUM -> "enum"
            descriptor.kind == PrimitiveKind.BOOLEAN -> "bool"
            descriptor.kind in setOf(PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG) -> "int"
            descriptor.kind in setOf(PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE) -> "double"
            descriptor.kind == StructureKind.LIST ->
                if (descriptor.elementsCount > 0 && descriptor.getElementDescriptor(0).kind == PrimitiveKind.STRING) "stringList" else "json"
            descriptor.kind == PrimitiveKind.STRING -> "string"
            else -> "json"
        }
    }

    private suspend fun get(body: JsonObject?): ControlResponse {
        val keys = body?.strings("keys") ?: return ControlResponse.error(400, "keys is required")
        val known = keys.filter { it in controllableByKey }
        return ok(obj("settings" to settings(known)["settings"], "unknown" to keys.filterNot { it in known }))
    }

    private suspend fun set(body: JsonObject?): ControlResponse {
        val values = requestedValues(body) ?: return ControlResponse.error(400, "key and value, or values, is required")
        if (values.keys.any { it !in controllableByKey }) return ControlResponse.error(404, "Unknown setting")
        val entries = linkedMapOf<String, JsonObject>()
        val removes = linkedSetOf<String>()
        for ((key, value) in values) {
            val setting = controllableByKey.getValue(key)
            if (value is JsonNull) {
                if (!setting.serializer.descriptor.isNullable) {
                    return ControlResponse.error(400, "$key cannot be null")
                }
                removes += key
                continue
            }
            validateOptionValue(setting, value)?.let { error ->
                return ControlResponse.error(400, error)
            }
            entries[key] = backup.controlEntry(key, value) ?: return ControlResponse.error(400, "Bad setting value for $key")
        }
        if (entries.isNotEmpty() && !backup.controlEntriesAccepted(entries)) {
            return ControlResponse.error(400, "Bad setting value")
        }
        val result = backup.applyEntriesAccepted(entries, removes)
        if (result.keys.size != entries.size + removes.size) return ControlResponse.error(400, "Bad setting value")
        return ok(settings(values.keys))
    }

    /** Server-side option-list validation for ID lists and constrained string settings. Returns an error message or null. */
    private suspend fun validateOptionValue(setting: AppSetting<*>, value: JsonElement): String? {
        val key = setting.key
        return when {
            key == AppSettings.streamingServices.key -> {
                val ids = stringListOrNull(value) ?: return "$key must be a list of streaming service IDs"
                val valid = StreamingServices.ALL.mapTo(hashSetOf()) { it.id.toString() }
                val invalid = ids.firstOrNull { it !in valid }
                if (invalid != null) "Unknown streaming service ID: $invalid" else null
            }
            key == AppSettings.sidebarShortcuts.key -> {
                val ids = stringListOrNull(value) ?: return "$key must be a list of shortcut IDs"
                val valid = SidebarShortcut.entries.mapTo(hashSetOf()) { it.name }
                val invalid = ids.firstOrNull { it !in valid }
                if (invalid != null) "Unknown sidebar shortcut ID: $invalid" else null
            }
            key.startsWith(TRACKER_FILTER_IDS_PREFIX) -> {
                val ids = stringListOrNull(value) ?: return "$key must be a list of library IDs"
                if (ids.isEmpty()) return null
                val locked = control.lockState().lockedOutKeys
                val known = app.servers.libraries.state.value.libraries
                    .filterNot { it.globalKey in locked }
                    .mapTo(hashSetOf()) { it.globalKey }
                @Suppress("UNCHECKED_CAST")
                val existing = (app.graph.data.deviceSettings.value(setting as AppSetting<List<String>>))
                    .filterNot { it in locked }
                    .toSet()
                val invalid = ids.firstOrNull { it !in known && it !in existing }
                if (invalid != null) "Unknown library ID for $key" else null
            }
            key == AppSettings.appLocale.key -> {
                val raw = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return "$key must be a language code"
                val valid = AppLocale.entries.mapTo(hashSetOf()) { it.storedName }
                if (raw !in valid) "Unknown language: $raw" else null
            }
            key == AppSettings.backgroundTexture.key -> {
                val raw = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return "$key must be a texture name"
                if (raw !in BACKGROUND_TEXTURES) "Unknown background texture: $raw" else null
            }
            key == AppSettings.base16Accent.key -> {
                val raw = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return "$key must be an accent slot or hex colour"
                if (raw !in BASE16_ACCENT_SLOTS && !HEX_COLOR.matches(raw)) "Invalid base16 accent: $raw" else null
            }
            key == AppSettings.base16Scheme.key -> {
                val raw = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return "$key must be a scheme ID"
                val installed = app.graph.data.deviceSettings.value(AppSettings.base16Installed)
                val valid = Base16Bundled.schemes.mapTo(hashSetOf()) { it.id } + installed.map { it.id }
                if (raw !in valid) "Unknown theme scheme: $raw" else null
            }
            else -> null
        }
    }

    private fun stringListOrNull(element: JsonElement): List<String>? {
        val array = element as? JsonArray ?: return null
        return array.map { item -> (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
    }

    private suspend fun export(): ControlResponse {
        val now = Clock.System.now()
        val prefs = linkedMapOf<String, com.edde746.plezy.settings.sync.RemoteEntry>()
        val values = app.graph.data.deviceSettings.values(controllable)
        for (index in controllable.indices) {
            @Suppress("UNCHECKED_CAST") val typed = controllable[index] as AppSetting<Any?>
            val value = json.encodeToJsonElement(typed.serializer, values[index])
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
        val skippedReasons = linkedMapOf<String, String>()
        val writes = linkedMapOf<String, JsonObject>()
        val removes = linkedSetOf<String>()
        var gates: List<String>? = null
        for ((key, entry) in remote.prefs) {
            if (key == SyncKeys.PIN_LOCK_GATES) {
                gates = (entry.value?.get("value") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
                if (gates == null) skipped += key
            } else if (key !in controllableByKey && key !in IMPORTABLE_HIDDEN_KEYS && key !in SettingsBackup.LEGACY_SIDEBAR_KEYS) {
                skipped += key
                skippedReasons[key] = EXCLUDED_IMPORT_REASONS[key] ?: "This setting is not supported by this build"
            } else if (entry.value == null) removes += key else writes[key] = entry.value
        }
        if (!backup.controlEntriesAccepted(writes)) return ControlResponse.error(400, "Invalid settings value")
        val applied = backup.applyEntriesAccepted(writes, removes)
        // Lock gates last, and only through the sync bridge: refused while the lock is closed, never an alwaysOn gate.
        gates?.let { if (!com.edde746.plezy.settings.sync.LibraryLockSyncGates(app.servers.libraryLocks).apply(syncableGates(it))) skipped += SyncKeys.PIN_LOCK_GATES }
        return ok(obj(
            "applied" to applied.result.keysImported,
            "migrated" to applied.migrated.toList(),
            "skipped" to skipped.toList(),
            "skippedReasons" to JsonObject(skippedReasons.mapValues { JsonPrimitive(it.value) }),
        ))
    }

    internal companion object {
        private const val TRACKER_FILTER_IDS_PREFIX = "tracker_library_filter_ids_"
        private val BACKGROUND_TEXTURES = setOf("none", "dots", "grid", "scanlines")
        private val BASE16_ACCENT_SLOTS = (8..15).map { "base0${it.toString(16).uppercase()}" }.toSet()
        private val HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")

        /** Portable keys intentionally excluded from the generic remote Settings list. */
        internal val HIDDEN_KEYS: Set<String> = setOf(
            AppSettings.remoteControl.key,
            AppSettings.remoteControlName.key,
            AppSettings.sidebarLibraryPins.key,
            AppSettings.sidebarLibraries.key,
            AppSettings.sidebarShortcuts.key,
            AppSettings.downloadsInSidebar.key,
            AppSettings.showExploreTab.key,
            AppSettings.base16Installed.key,
            AppSettings.mediaManagerSidebar.key,
            AppSettings.tvCornerSpotlightBackdrop.key,
            AppSettings.backgroundDownloadWarningAck.key,
            AppSettings.scopedPlayerPrefValues.key,
        )

        /** Hidden from the generic editor, but still real portable preferences accepted from a settings document. */
        internal val IMPORTABLE_HIDDEN_KEYS = setOf(
            AppSettings.base16Installed.key,
            AppSettings.scopedPlayerPrefValues.key,
        )

        /** Keys retained for compatibility but deliberately not restored onto another device. */
        internal val EXCLUDED_IMPORT_REASONS = mapOf(
            AppSettings.tvCornerSpotlightBackdrop.key to "Retired setting retained only for settings-file round trips",
            AppSettings.backgroundDownloadWarningAck.key to "Device-local warning acknowledgement",
        )
    }
}
