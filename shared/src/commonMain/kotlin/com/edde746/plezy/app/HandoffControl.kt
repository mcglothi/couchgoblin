package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.log.Log
import com.edde746.plezy.model.ServerId
import com.edde746.plezy.presentation.navigation.excludedFromPlay
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToLong

/**
 * Fork: receiving endpoint for "Continue on another device" (`POST /handoff`).
 * Resolves the requested item on this device's own server connection, enforces library locks
 * (in addition to ControlServer's bearer-token and webUiLock checks), and starts playback here.
 */
internal class HandoffControl(private val control: AppControl) {
    private val app get() = control.app

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute(
            "POST",
            "/handoff",
            "Starts playback of a server item at a given position on this device",
            body = "{serverId, ratingKey, positionMs?}",
        ) { handoff(it) },
    )

    private suspend fun handoff(body: JsonObject?): ControlResponse {
        val rawServerId = (body?.string("serverId") ?: body?.string("server"))?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ControlResponse.error(400, "serverId is required")
        val serverId = ServerId.tryParse(rawServerId)
            ?: return ControlResponse.error(400, "Invalid serverId")
        val ratingKey = (body?.string("ratingKey") ?: body?.string("itemId"))?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ControlResponse.error(400, "ratingKey is required")
        val position = parsePositionMs(body)
        if (position is PositionParse.Invalid) return ControlResponse.error(400, position.message)
        val positionMs = (position as PositionParse.Valid).positionMs

        val client = app.servers.manager.client(serverId)
            ?: return ControlResponse(
                403,
                obj("error" to "This device does not have access to that server", "code" to CODE_NO_SERVER_ACCESS).toString(),
            )

        val item = try {
            client.fetchItem(ratingKey)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, e) { "Handoff could not fetch item $ratingKey on server ${serverId.value}" }
            return ControlResponse(
                502,
                obj("error" to "Could not reach that media server", "code" to CODE_SERVER_ERROR).toString(),
            )
        } ?: return ControlResponse(
            404,
            obj("error" to "Item not found on this device's server", "code" to CODE_ITEM_NOT_FOUND).toString(),
        )

        if (excludedFromPlay(item.libraryGlobalKey, emptySet(), control.lockState().lockedOutKeys)) {
            return ControlResponse(
                403,
                obj("error" to "Locked: unlock CouchGoblin first", "code" to CODE_LIBRARY_LOCKED).toString(),
            )
        }
        if (!item.kind.isVideo) {
            return ControlResponse.error(400, "Item is not a playable video")
        }

        app.acceptHandoff(serverId, item, positionMs)
        return ok(
            obj(
                "accepted" to true,
                "serverId" to serverId.value,
                "ratingKey" to item.id,
                "title" to item.title,
                "positionMs" to (positionMs ?: 0L),
            ),
        )
    }

    private sealed interface PositionParse {
        data class Valid(val positionMs: Long?) : PositionParse
        data class Invalid(val message: String) : PositionParse
    }

    private fun parsePositionMs(body: JsonObject?): PositionParse {
        val msElement = body?.get("positionMs")
        if (msElement != null && msElement !is JsonNull) {
            val primitive = (msElement as? JsonPrimitive)?.takeIf { !it.isString }
                ?: return PositionParse.Invalid("positionMs must be a non-negative number")
            val parsed = primitive.longOrNull
                ?: primitive.doubleOrNull?.takeIf { it.isFinite() }?.roundToLong()
                ?: return PositionParse.Invalid("positionMs must be a non-negative number")
            if (parsed < 0L) return PositionParse.Invalid("positionMs must be a non-negative number")
            return PositionParse.Valid(parsed)
        }
        val secElement = body?.get("positionSeconds")
        if (secElement != null && secElement !is JsonNull) {
            val primitive = (secElement as? JsonPrimitive)?.takeIf { !it.isString }
                ?: return PositionParse.Invalid("positionSeconds must be a non-negative number")
            val parsed = primitive.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 }
                ?: return PositionParse.Invalid("positionSeconds must be a non-negative number")
            return PositionParse.Valid((parsed * 1000.0).roundToLong())
        }
        return PositionParse.Valid(null)
    }

    internal companion object {
        private const val TAG = "HandoffControl"
        const val CODE_NO_SERVER_ACCESS = "no_server_access"
        const val CODE_ITEM_NOT_FOUND = "item_not_found"
        const val CODE_LIBRARY_LOCKED = "library_locked"
        const val CODE_SERVER_ERROR = "server_error"
    }
}
