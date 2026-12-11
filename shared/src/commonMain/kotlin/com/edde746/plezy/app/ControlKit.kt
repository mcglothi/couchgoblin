package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.servers.LibraryLockState
import com.edde746.plezy.servers.LockGate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Fork: how the app lock covers a remote endpoint, mirroring [com.edde746.plezy.presentation.navigation.RouteLock]. The
 * router checks it against the lock's current state before the handler runs; a locked endpoint answers 403 and never
 * opens a PIN prompt on the TV.
 */
internal sealed interface ControlGate {
    /** Open to any paired remote. */
    data object None : ControlGate

    /** A part of Settings: [section] null for "All of Settings" only, else that section too. */
    data class Settings(val section: LockGate?) : ControlGate

    /** A feature gate (Media Manager, Calendar, Delete media, ...). */
    data class Feature(val gate: LockGate) : ControlGate

    /** Every one of [gates] must be open. */
    data class All(val gates: List<ControlGate>) : ControlGate

    /** The lock must be open (or not set up): the lock's own settings. */
    data object Unlocked : ControlGate

    /** Decided per request from its body (a setting's section, a navigation target). Null: not decidable, so [None]. */
    class Dynamic(val describe: String, val resolve: (JsonObject?) -> ControlGate?) : ControlGate
}

/** Fork: whether [gate] keeps an endpoint closed under [state] for [body]. Pure: no PIN prompt, no storage. */
internal fun controlGateBlocks(gate: ControlGate, state: LibraryLockState, body: JsonObject?): Boolean = when (gate) {
    ControlGate.None -> false
    is ControlGate.Settings -> state.blocksSettings(gate.section)
    is ControlGate.Feature -> state.blocks(gate.gate)
    is ControlGate.All -> gate.gates.any { controlGateBlocks(it, state, body) }
    ControlGate.Unlocked -> state.config.isSetUp && !state.unlocked
    is ControlGate.Dynamic -> gate.resolve(body)?.let { controlGateBlocks(it, state, body) } ?: false
}

/** Fork: the gate's name for `/schema` and 403 bodies, e.g. `settings`, `settings:SETTINGS_PLAYBACK`, `MEDIA_MANAGER`. */
internal fun ControlGate.describe(): String? = when (this) {
    ControlGate.None -> null
    is ControlGate.Settings -> if (section == null) "SETTINGS" else "SETTINGS+${section.name}"
    is ControlGate.Feature -> gate.name
    is ControlGate.All -> gates.mapNotNull { it.describe() }.joinToString("+").ifEmpty { null }
    ControlGate.Unlocked -> "UNLOCKED"
    is ControlGate.Dynamic -> describe
}

/**
 * Fork: one endpoint of the remote-control API. [path] is matched exactly (no query strings: the server drops them, so
 * arguments go in the JSON body). [summary] and [body] (a short description of the body's fields) feed `GET /schema`.
 */
internal class ControlRoute(
    val method: String,
    val path: String,
    val summary: String,
    val body: String? = null,
    val gate: ControlGate = ControlGate.None,
    val handler: suspend (JsonObject?) -> ControlResponse,
)

/** Fork: the most items one list in a response carries; a longer list is cut and flagged `"truncated": true`. */
internal const val MAX_LIST_ITEMS = 200

internal fun ok(body: JsonObject) = ControlResponse(200, body.toString())

internal fun forbidden(gate: ControlGate) = ControlResponse(
    403,
    obj("error" to "Locked: unlock CouchGoblin first", "gate" to gate.describe()).toString(),
)

internal fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.double(name: String): Double? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

internal fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

internal fun JsonObject.bool(name: String): Boolean? = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonObject.strings(name: String): List<String>? =
    (this[name] as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }

internal fun jsonArray(items: Iterable<Any?>): JsonArray = JsonArray(items.map { jsonValue(it) })

internal fun obj(vararg fields: Pair<String, Any?>): JsonObject = JsonObject(fields.associate { (k, v) -> k to jsonValue(v) })

private fun jsonValue(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Iterable<*> -> jsonArray(v)
    else -> JsonPrimitive(v.toString())
}
