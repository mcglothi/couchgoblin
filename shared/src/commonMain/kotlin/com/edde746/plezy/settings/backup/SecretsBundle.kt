package com.edde746.plezy.settings.backup

import com.edde746.plezy.arr.ArrConnection
import com.edde746.plezy.arr.ArrConnections
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.data.connections.ConnectionStore
import com.edde746.plezy.data.connections.StoredConnection
import com.edde746.plezy.monitoring.MonitorService
import com.edde746.plezy.monitoring.ServiceConnection
import com.edde746.plezy.monitoring.ServiceConnections
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileConnection
import com.edde746.plezy.profiles.ProfileConnectionRegistry
import com.edde746.plezy.profiles.ProfileRegistry
import com.edde746.plezy.seerr.SeerrSession
import com.edde746.plezy.seerr.SeerrSessionStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The harmless labels displayed before restoring encrypted sign-ins. */
data class SecretsSummary(val servers: List<String>, val profiles: List<String>, val services: List<String>)

/**
 * Fork: a meaning-level representation of sign-ins. It deliberately uses the stores' public APIs, never copies
 * arbitrary [com.edde746.plezy.secrets.SecretStore] keys, so device security and control-plane secrets stay local.
 */
class SecretsBundle(
    private val connections: ConnectionStore,
    private val profiles: ProfileRegistry,
    private val bindings: ProfileConnectionRegistry,
    private val arr: (String) -> ArrConnections,
    private val monitoring: (String) -> ServiceConnections,
    private val seerr: SeerrSessionStore,
) {
    /** Collects restorable sign-ins as UTF-8 JSON. */
    suspend fun collect(): ByteArray {
        val savedConnections = connections.list()
        val savedProfiles = profiles.list().map { it.copy(pinHash = null) }
        val savedBindings = bindings.listAll()
        // Plex Home users and other non-local profiles hold service keys too: every profile a binding names counts.
        val profileIds = (savedProfiles.map { it.id } + savedBindings.map { it.profileId }).distinct().sorted()
        val arrRows = mutableListOf<JsonObject>()
        val monitorRows = mutableListOf<JsonObject>()
        val seerrRows = mutableListOf<JsonObject>()
        for (profileId in profileIds) {
            for (service in ArrService.entries) arr(profileId).get(service)?.let { value ->
                arrRows += buildJsonObject { put("profileId", profileId); put("service", service.id); put("url", value.url); put("apiKey", value.apiKey) }
            }
            for (service in MonitorService.entries) monitoring(profileId).get(service)?.let { value ->
                monitorRows += buildJsonObject {
                    put("profileId", profileId); put("service", service.id); put("url", value.url)
                    put("apiKey", value.apiKey); put("username", value.username); put("password", value.password)
                }
            }
            seerr.load(profileId)?.let { value -> seerrRows += buildJsonObject { put("profileId", profileId); put("session", value.toJson()) } }
        }
        val root = buildJsonObject {
            put("v", 1)
            put("connections", JsonArray(savedConnections.map(::connectionJson)))
            put("profiles", JsonArray(savedProfiles.map(::profileJson)))
            put("bindings", JsonArray(savedBindings.map(::bindingJson)))
            put("arr", JsonArray(arrRows)); put("monitoring", JsonArray(monitorRows)); put("seerr", JsonArray(seerrRows))
        }
        return root.toString().encodeToByteArray()
    }

    /** Returns only labels from an encrypted bundle, without changing local data. */
    fun summary(bytes: ByteArray): SecretsSummary {
        val root = decode(bytes)
        val servers = root.array("connections").mapNotNull { row -> row as? JsonObject }.flatMap { connection ->
            val config = connection["config"] as? JsonObject ?: return@flatMap emptyList()
            val names = (config["servers"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("name") }
            if (names.isEmpty()) listOfNotNull(config.string("serverName")) else names
        }.distinct().sorted()
        val profileNames = root.array("profiles").mapNotNull { (it as? JsonObject)?.string("displayName") }.distinct().sorted()
        val serviceNames = (root.array("arr").mapNotNull { (it as? JsonObject)?.string("service") }
            .mapNotNull { id -> ArrService.entries.firstOrNull { it.id == id }?.title } +
            root.array("monitoring").mapNotNull { (it as? JsonObject)?.string("service") }
                .mapNotNull { id -> MonitorService.entries.firstOrNull { it.id == id }?.title } +
            root.array("seerr").map { "Seerr" }).distinct().sorted()
        return SecretsSummary(servers, profileNames, serviceNames)
    }

    /** Merges the bundle's entities into local stores; existing entities absent from it are retained. */
    suspend fun restore(bytes: ByteArray): SecretsSummary {
        val root = decode(bytes)
        root.array("connections").mapNotNull { it as? JsonObject }.forEach { row ->
            connection(row)?.let { connections.upsert(it) }
        }
        // A profile already here keeps its own PIN; a restored one comes back without one (PINs are never backed up).
        val existing = profiles.list().associateBy { it.id }
        root.array("profiles").mapNotNull { it as? JsonObject }.forEach { row ->
            profile(row)?.let { restored -> profiles.upsert(restored.copy(pinHash = existing[restored.id]?.pinHash)) }
        }
        root.array("bindings").mapNotNull { it as? JsonObject }.forEach { row ->
            binding(row)?.let { bindings.upsert(it) }
        }
        root.array("arr").mapNotNull { it as? JsonObject }.forEach { row ->
            val id = row.string("profileId") ?: return@forEach
            val service = ArrService.entries.firstOrNull { it.id == row.string("service") } ?: return@forEach
            val url = row.string("url") ?: return@forEach
            val key = row.string("apiKey") ?: return@forEach
            runCatching { ArrConnection(url, key) }.getOrNull()?.let { arr(id).put(service, it) }
        }
        root.array("monitoring").mapNotNull { it as? JsonObject }.forEach { row ->
            val id = row.string("profileId") ?: return@forEach
            val service = MonitorService.entries.firstOrNull { it.id == row.string("service") } ?: return@forEach
            val url = row.string("url") ?: return@forEach
            runCatching { ServiceConnection(url, row.string("apiKey").orEmpty(), row.string("username").orEmpty(), row.string("password").orEmpty()) }
                .getOrNull()?.let { value -> runCatching { value.validate(service) }.getOrNull()?.let { monitoring(id).put(service, it) } }
        }
        root.array("seerr").mapNotNull { it as? JsonObject }.forEach { row ->
            val id = row.string("profileId") ?: return@forEach
            val session = row["session"] as? JsonObject ?: return@forEach
            runCatching { SeerrSession.fromJson(session) }.getOrNull()?.let { seerr.save(id, it) }
        }
        return summary(bytes)
    }

    private fun decode(bytes: ByteArray): JsonObject = try {
        Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
    } catch (_: Throwable) { throw BackupError.Invalid("Invalid encrypted sign-ins") }

    private fun connectionJson(value: StoredConnection) = buildJsonObject {
        put("id", value.id); put("kind", value.kind.id); put("config", value.config); put("createdAt", value.createdAt)
        value.lastAuthenticatedAt?.let { put("lastAuthenticatedAt", it) }
    }
    private fun profileJson(value: LocalProfile) = buildJsonObject {
        put("id", value.id); put("displayName", value.displayName); value.avatarThumbUrl?.let { put("avatarThumbUrl", it) }
        put("sortOrder", value.sortOrder); put("createdAt", value.createdAt); value.lastUsedAt?.let { put("lastUsedAt", it) }
    }
    private fun bindingJson(value: ProfileConnection) = buildJsonObject {
        put("profileId", value.profileId); put("connectionId", value.connectionId); value.userToken?.let { put("userToken", it) }
        put("userIdentifier", value.userIdentifier); put("isDefault", value.isDefault); value.tokenAcquiredAt?.let { put("tokenAcquiredAt", it) }
        value.lastUsedAt?.let { put("lastUsedAt", it) }
    }
    private fun connection(row: JsonObject): StoredConnection? = runCatching {
        val id = requireNotNull(row.string("id")); val kind = com.edde746.plezy.model.BackendKind.fromId(requireNotNull(row.string("kind")))
        StoredConnection(id, kind, requireNotNull(row["config"] as? JsonObject), requireNotNull(row.long("createdAt")), row.long("lastAuthenticatedAt"))
    }.getOrNull()
    private fun profile(row: JsonObject): LocalProfile? = runCatching {
        LocalProfile(requireNotNull(row.string("id")), requireNotNull(row.string("displayName")), row.string("avatarThumbUrl"), null,
            row.long("sortOrder") ?: 0, requireNotNull(row.long("createdAt")), row.long("lastUsedAt"))
    }.getOrNull()
    private fun binding(row: JsonObject): ProfileConnection? = runCatching {
        ProfileConnection(requireNotNull(row.string("profileId")), requireNotNull(row.string("connectionId")), row.string("userToken"),
            requireNotNull(row.string("userIdentifier")), row.bool("isDefault") ?: false, row.long("tokenAcquiredAt"), row.long("lastUsedAt"))
    }.getOrNull()
    private fun JsonObject.array(key: String) = this[key] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.bool(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
}
