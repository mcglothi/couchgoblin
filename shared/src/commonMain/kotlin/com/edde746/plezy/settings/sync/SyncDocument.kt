package com.edde746.plezy.settings.sync

import com.edde746.plezy.servers.LockGate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Instant

internal fun SyncConfig.json() = buildJsonObject {
    put("provider", provider)
    if (baseUrl != null) {
        put("baseUrl", baseUrl)
    }
    put("owner", owner)
    put("repo", repo)
    put("branch", branch)
    put("pathPrefix", pathPrefix)
}

internal fun JsonObject.config(): SyncConfig {
    fun required(name: String): String = this[name]?.jsonPrimitive?.contentOrNull
        ?: throw SyncError.Invalid("Saved sync configuration is missing $name")

    return SyncConfig(
        required("provider"),
        this["baseUrl"]?.jsonPrimitive?.contentOrNull,
        required("owner"),
        required("repo"),
        this["branch"]?.jsonPrimitive?.contentOrNull ?: "main",
        this["pathPrefix"]?.jsonPrimitive?.contentOrNull ?: "couchgoblin",
    )
}

/** The ledger as stored: per key its value, or `deleted` for a setting at its default, and when it last changed. */
internal fun Ledger.json() = JsonObject(
    entries.mapValues { (_, entry) ->
        buildJsonObject {
            if (entry.value != null) {
                put("value", entry.value)
            } else {
                put("deleted", true)
            }
            put("modifiedAt", entry.modifiedAt.toString())
        }
    },
)

internal fun ledger(json: JsonObject) = Ledger(
    json.mapNotNull { (key, raw) ->
        val entry = raw as? JsonObject ?: return@mapNotNull null
        val modifiedAt = entry["modifiedAt"]?.jsonPrimitive?.contentOrNull
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return@mapNotNull null
        key to RemoteEntry(entry["value"] as? JsonObject, modifiedAt)
    }.toMap(),
)

internal fun gateEntry(gates: List<String>) = buildJsonObject {
    put("type", "stringList")
    put("value", JsonArray(gates.map(::JsonPrimitive)))
}

/** Enforce the security boundary even when an adapter or remote file supplies always-on gates. */
internal fun syncableGates(gates: List<String>): List<String> = gates.filter { encoded ->
    val gate = runCatching { LockGate.valueOf(encoded.substringBefore('=')) }.getOrNull()
    gate != null && !gate.alwaysOn && encoded.substringAfter('=', "") in setOf("on", "off")
}.sorted()

private val syncJson = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

/** The remote file: `{"syncFormat":1,"updatedAt","updatedBy","prefs":{key:{"type","value","modifiedAt"} | {"deleted":true,"modifiedAt"}}}`. */
internal fun RemoteDoc.encode(device: SyncDeviceClass): ByteArray {
    val entries = prefs.mapValues { (key, entry) ->
        buildJsonObject {
            if (entry.value != null) {
                put("type", entry.value["type"] ?: throw SyncError.Invalid("Missing type for $key"))
                put("value", entry.value["value"] ?: throw SyncError.Invalid("Missing value for $key"))
            } else {
                put("deleted", true)
            }
            put("modifiedAt", entry.modifiedAt.toString())
        }
    }
    val document = buildJsonObject {
        put("syncFormat", 1)
        put("updatedAt", updatedAt.toString())
        put("updatedBy", device.id)
        put("prefs", JsonObject(entries))
    }
    return syncJson.encodeToString(JsonElement.serializer(), document).encodeToByteArray()
}

internal fun RemoteDoc.Companion.decode(bytes: ByteArray): RemoteDoc {
    val root = try {
        Json.parseToJsonElement(bytes.decodeToString()).jsonObject
    } catch (_: Exception) {
        throw SyncError.Invalid("Invalid settings sync document")
    }
    val format = root["syncFormat"]?.jsonPrimitive?.intOrNull
        ?: throw SyncError.Invalid("Missing syncFormat")
    if (format > 1) throw SyncError.Invalid("Unsupported settings sync format: $format")

    val prefsObject = root["prefs"] as? JsonObject ?: throw SyncError.Invalid("Missing prefs object")
    val prefs = linkedMapOf<String, RemoteEntry>()
    for ((key, raw) in prefsObject) {
        val entry = raw as? JsonObject ?: throw SyncError.Invalid("Invalid entry for $key")
        val modifiedAt = entry["modifiedAt"]?.jsonPrimitive?.contentOrNull
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: throw SyncError.Invalid("Invalid modifiedAt for $key")
        val deleted = entry["deleted"]?.jsonPrimitive?.booleanOrNull == true
        val value = if (deleted) {
            null
        } else {
            val type = entry["type"] ?: throw SyncError.Invalid("Missing type for $key")
            val rawValue = entry["value"] ?: throw SyncError.Invalid("Missing value for $key")
            buildJsonObject {
                put("type", type)
                put("value", rawValue)
            }
        }
        prefs[key] = RemoteEntry(value, modifiedAt)
    }

    val updatedAt = root["updatedAt"]?.jsonPrimitive?.contentOrNull
        ?.let { runCatching { Instant.parse(it) }.getOrNull() }
        ?: throw SyncError.Invalid("Invalid updatedAt")
    return RemoteDoc(updatedAt, root["updatedBy"]?.jsonPrimitive?.contentOrNull ?: "unknown", prefs)
}
