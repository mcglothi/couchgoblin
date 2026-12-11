package com.edde746.plezy.settings.backup

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.secrets.SecretStore
import com.edde746.plezy.settings.AppSettings
import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One configured backup destination. [fields] deliberately never includes its password or bearer token. */
data class DestinationConfig(val id: String, val kind: DestinationKind, val label: String, val fields: Map<String, String>)

/** Fork: persists local backup destination coordinates while keeping credentials in [SecretStore]. */
class BackupDestinations(
    private val settings: DeviceSettingsRepository,
    private val secrets: SecretStore,
    private val http: HttpClient,
    private val filesDirectory: String,
) {
    /** The configured destinations plus this device's permanent local destination. */
    suspend fun list(): List<DestinationConfig> = listStored().filterNot { it.id == DEVICE_ID }.let { listOf(device) + it }

    /** A destination by id, including [device]. */
    suspend fun get(id: String): DestinationConfig? = if (id == DEVICE_ID) device else listStored().firstOrNull { it.id == id }

    /** Stores coordinates and, when non-null, replaces the secret. A null [secret] keeps the existing secret. */
    suspend fun save(config: DestinationConfig, secret: String? = null) {
        if (config.id == DEVICE_ID || config.kind == DestinationKind.DEVICE || config.kind == DestinationKind.GIT) {
            throw BackupError.Invalid("The built-in device destination cannot be changed")
        }
        validate(config)
        settings.update(AppSettings.backupDestinations) { current ->
            val entries = decode(current).filterNot { it.id == config.id } + config
            JsonArray(entries.sortedBy { it.label.lowercase() }.map(::encode))
        }
        if (secret != null) secrets.put(secretKey(config.id), secret.encodeToByteArray())
    }

    /** Removes a saved destination and its secret. The built-in device destination remains. */
    suspend fun remove(id: String) {
        if (id == DEVICE_ID) throw BackupError.Invalid("The built-in device destination cannot be removed")
        settings.update(AppSettings.backupDestinations) { JsonArray(decode(it).filterNot { config -> config.id == id }.map(::encode)) }
        secrets.delete(secretKey(id))
    }

    /** Builds a destination ready to check, list, restore, or write. */
    suspend fun create(config: DestinationConfig): BackupDestination {
        if (config.id == DEVICE_ID && config.kind == DestinationKind.DEVICE) return DeviceDestination("$filesDirectory/backups")
        validate(config)
        val secret = secrets.get(secretKey(config.id))?.decodeToString()?.takeIf { it.isNotBlank() }
            ?: throw BackupError.Invalid("A password or token is required")
        return when (config.kind) {
            DestinationKind.DEVICE -> throw BackupError.Invalid("Only the built-in device destination is available")
            DestinationKind.WEBDAV -> WebDavDestination(http, WebDavConfig(config.require("url"), config.require("username"), secret))
            DestinationKind.SMB -> SmbDestination(SmbConfig(config.require("host"), config.require("share"),
                config.fields["folder"].orEmpty().ifBlank { "CouchGoblin" }, config.fields["domain"].orEmpty(), config.require("username"), secret))
            DestinationKind.LAN -> LanDestination(http, LanConfig(config.require("host"), config.fields["port"].orEmpty().ifBlank { "48650" }.toInt(), secret))
            DestinationKind.GIT -> throw BackupError.Invalid("Git Sync is configured on the Sync page")
        }
    }

    private suspend fun listStored(): List<DestinationConfig> = decode(settings.value(AppSettings.backupDestinations))

    private fun validate(config: DestinationConfig) {
        if (!ID.matches(config.id)) throw BackupError.Invalid("Destination id may use letters, numbers, dashes, and underscores")
        if (config.label.trim().isEmpty()) throw BackupError.Invalid("Destination name is required")
        when (config.kind) {
            DestinationKind.WEBDAV -> {
                val url = config.require("url")
                val parsed = runCatching { Url(url) }.getOrNull()
                if (parsed == null || parsed.protocol.name !in setOf("http", "https") || parsed.host.isBlank() ||
                    !parsed.user.isNullOrEmpty() || !parsed.password.isNullOrEmpty() || !parsed.parameters.isEmpty() || parsed.fragment.isNotEmpty()) {
                    throw BackupError.Invalid("WebDAV URL must be an http(s) folder URL")
                }
                config.require("username")
            }
            DestinationKind.SMB -> { config.require("host"); config.require("share"); config.require("username") }
            DestinationKind.LAN -> {
                config.require("host")
                config.fields["port"]?.takeIf { it.isNotBlank() }?.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: if (config.fields["port"]?.isBlank() == false) throw BackupError.Invalid("LAN port must be between 1 and 65535") else Unit
            }
            DestinationKind.DEVICE, DestinationKind.GIT -> Unit
        }
    }

    private fun DestinationConfig.require(name: String): String = fields[name]?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw BackupError.Invalid("${name.replaceFirstChar(Char::uppercase)} is required")

    private fun decode(value: JsonArray?): List<DestinationConfig> = value.orEmpty().mapNotNull { raw ->
        val objectValue = raw as? JsonObject ?: return@mapNotNull null
        val id = objectValue.string("id") ?: return@mapNotNull null
        val kind = objectValue.string("kind")?.let { wire -> DestinationKind.entries.firstOrNull { it.id == wire } } ?: return@mapNotNull null
        val label = objectValue.string("label") ?: return@mapNotNull null
        val fields = (objectValue["fields"] as? JsonObject)?.mapNotNull { (name, field) ->
            (field as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { name to it }
        }?.toMap().orEmpty()
        DestinationConfig(id, kind, label, fields)
    }.filter { it.id != DEVICE_ID && it.kind !in setOf(DestinationKind.DEVICE, DestinationKind.GIT) }

    private fun encode(config: DestinationConfig) = buildJsonObject {
        put("id", config.id); put("kind", config.kind.id); put("label", config.label)
        put("fields", JsonObject(config.fields.entries.sortedBy { it.key }.associate { it.key to JsonPrimitive(it.value) }))
    }

    private fun JsonObject.string(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun secretKey(id: String) = "backup.dest.$id.secret"

    private companion object {
        val ID = Regex("[A-Za-z0-9_-]{1,64}")
        val device = DestinationConfig(DEVICE_ID, DestinationKind.DEVICE, "This device", emptyMap())
        const val DEVICE_ID = "device"
    }
}
