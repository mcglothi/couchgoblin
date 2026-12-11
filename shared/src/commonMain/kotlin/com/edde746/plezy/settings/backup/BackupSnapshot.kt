package com.edde746.plezy.settings.backup

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Instant

/** Fork: the portable settings export plus CouchGoblin snapshot metadata and an optional encrypted sign-in bundle. */
data class BackupSnapshot(
    val prefs: JsonObject,
    val appVersion: String,
    val exportedAt: Instant,
    val platform: String,
    val deviceName: String = "",
    val deviceClass: String = "",
    val secrets: JsonObject? = null,
) {
    /** Encodes this snapshot in the old settings-export-compatible JSON format. */
    fun encode(): ByteArray = json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("formatVersion", 1)
        put("appVersion", appVersion)
        put("exportedAt", exportedAt.toString())
        put("platform", platform)
        put("prefs", prefs)
        put("couchgoblinBackup", 1)
        put("deviceName", deviceName)
        put("deviceClass", deviceClass)
        secrets?.let { put("secrets", it) }
    }).encodeToByteArray()

    companion object {
        const val MAX_BYTES = 5 * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true }

        /** Decodes a snapshot or an older plain settings export. */
        fun decode(bytes: ByteArray): BackupSnapshot {
            if (bytes.size > MAX_BYTES) throw BackupError.Invalid("Snapshot is larger than 5 MB")
            val file = try { json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as? JsonObject }
            catch (_: Throwable) { null } ?: throw BackupError.Invalid("The snapshot is not a JSON object")
            val version = file.int("formatVersion") ?: throw BackupError.Invalid("Missing formatVersion")
            if (version > 1) throw BackupError.Invalid("Unsupported formatVersion")
            file.int("couchgoblinBackup")?.let { if (it > 1) throw BackupError.Invalid("Unsupported backup format") }
            val prefs = file["prefs"] as? JsonObject ?: throw BackupError.Invalid("Missing prefs object")
            val at = file.string("exportedAt")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: throw BackupError.Invalid("The backup has no valid date")
            return BackupSnapshot(prefs, file.string("appVersion").orEmpty(), at, file.string("platform").orEmpty(),
                file.string("deviceName").orEmpty(), file.string("deviceClass").orEmpty(), file["secrets"] as? JsonObject)
        }

        private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.int(key: String) = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull
    }
}
