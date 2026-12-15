package com.edde746.plezy.control

import com.edde746.plezy.app.HandoffControl
import com.edde746.plezy.log.Log
import com.edde746.plezy.log.LogRedaction
import com.edde746.plezy.secrets.SecretStore
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Fork: payload sent to a peer's `POST /handoff` endpoint. */
data class HandoffPayload(
    val serverId: String,
    val ratingKey: String,
    val positionMs: Long,
)

/** Fork: outcome of sending a playback handoff to another CouchGoblin device. */
sealed interface HandoffResult {
    data class Success(val title: String?) : HandoffResult
    data class Unauthorized(val message: String) : HandoffResult
    data class SessionRequired(val message: String) : HandoffResult
    data class NoServerAccess(val message: String) : HandoffResult
    data class ItemNotFound(val message: String) : HandoffResult
    data class Refused(val status: Int, val message: String) : HandoffResult
    data class Unreachable(val message: String) : HandoffResult
}

/** Fork: outcome of unlocking a peer's web UI lock (`POST /ui/unlock`). */
sealed interface HandoffUnlockResult {
    data class Granted(val session: String, val expiresAt: Long) : HandoffUnlockResult
    data object NotRequired : HandoffUnlockResult
    data class Unauthorized(val message: String) : HandoffUnlockResult
    data class Invalid(val message: String, val retryAfterSeconds: Long?) : HandoffUnlockResult
    data class RateLimited(val message: String, val retryAfterSeconds: Long?) : HandoffUnlockResult
    data class Failed(val message: String) : HandoffUnlockResult
}

/**
 * Fork: stores per-peer remote-control bearer tokens in [SecretStore] and keeps `X-CG-Session` unlock tokens
 * strictly in memory for the current app session.
 */
class HandoffCredentialStore(private val secrets: SecretStore) {
    private val sessions = LinkedHashMap<String, String>()
    private val cachedTokens = LinkedHashMap<String, String?>()

    suspend fun token(peerId: String): String? {
        if (peerId in cachedTokens) return cachedTokens[peerId]
        val stored = secrets.get(secretKey(peerId))?.decodeToString()?.trim()?.takeIf { it.isNotEmpty() }
        stored?.let(LogRedaction::registerToken)
        cachedTokens[peerId] = stored
        return stored
    }

    suspend fun saveToken(peerId: String, token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return
        LogRedaction.registerToken(trimmed)
        secrets.put(secretKey(peerId), trimmed.encodeToByteArray())
        cachedTokens[peerId] = trimmed
    }

    suspend fun clearToken(peerId: String) {
        secrets.delete(secretKey(peerId))
        cachedTokens[peerId] = null
        sessions.remove(peerId)
    }

    fun session(peerId: String): String? = sessions[peerId]

    fun saveSession(peerId: String, session: String) {
        val trimmed = session.trim()
        if (trimmed.isEmpty()) return
        LogRedaction.registerToken(trimmed)
        sessions[peerId] = trimmed
    }

    fun clearSession(peerId: String) {
        sessions.remove(peerId)
    }

    internal companion object {
        private const val KEY_PREFIX = "fork.handoff.token."

        internal fun secretKey(peerId: String): String {
            val safe = peerId.trim().map { ch -> if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.') ch else '_' }.joinToString("")
            return "$KEY_PREFIX${safe.ifEmpty { "peer" }}"
        }
    }
}

/**
 * Fork: HTTP client for sending playback handoffs (`POST /handoff`) and web-lock unlocks (`POST /ui/unlock`)
 * to another CouchGoblin device on the LAN.
 */
class HandoffClient(
    private val http: HttpClient,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    suspend fun send(peer: ControlPeer, payload: HandoffPayload, token: String, session: String? = null): HandoffResult {
        val body = buildJsonObject {
            put("serverId", payload.serverId)
            put("ratingKey", payload.ratingKey)
            put("positionMs", payload.positionMs.coerceAtLeast(0L))
        }
        val (status, text) = try {
            withTimeout(timeoutMs) {
                val response = http.post("${peerBaseUrl(peer.host, peer.port)}/handoff") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    if (!session.isNullOrBlank()) header(SESSION_HEADER, session)
                    setBody(TextContent(body.toString(), ContentType.Application.Json))
                }
                response.status.value to response.bodyAsText()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, e) { "Handoff request to ${peer.host}:${peer.port} failed" }
            return HandoffResult.Unreachable(e.message.orEmpty())
        }

        val json = parseObject(text)
        val error = json?.string("error").orEmpty()
        val code = json?.string("code")
        return when {
            status in 200..299 -> HandoffResult.Success(json?.string("title"))
            status == 401 -> HandoffResult.Unauthorized(error.ifBlank { "Missing or wrong token" })
            status == 403 && error.equals(WEB_UI_SESSION_ERROR, ignoreCase = true) -> HandoffResult.SessionRequired(error)
            status == 403 && code == HandoffControl.CODE_NO_SERVER_ACCESS -> HandoffResult.NoServerAccess(error)
            status == 404 -> HandoffResult.ItemNotFound(error)
            else -> HandoffResult.Refused(status, error)
        }
    }

    suspend fun unlock(peer: ControlPeer, token: String, credential: String): HandoffUnlockResult {
        val body = buildJsonObject {
            put("pin", credential)
            put("password", credential)
        }
        val (status, text) = try {
            withTimeout(timeoutMs) {
                val response = http.post("${peerBaseUrl(peer.host, peer.port)}/ui/unlock") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    setBody(TextContent(body.toString(), ContentType.Application.Json))
                }
                response.status.value to response.bodyAsText()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, e) { "Unlock request to ${peer.host}:${peer.port} failed" }
            return HandoffUnlockResult.Failed(e.message.orEmpty())
        }

        val json = parseObject(text)
        val error = json?.string("error").orEmpty()
        val retryAfter = json?.long("retryAfterSeconds")
        return when (status) {
            200 -> {
                val session = json?.string("session")?.takeIf { it.isNotBlank() }
                    ?: return HandoffUnlockResult.Failed("Invalid unlock response")
                val expiresAt = json.long("expiresAt") ?: 0L
                HandoffUnlockResult.Granted(session, expiresAt)
            }
            401 -> HandoffUnlockResult.Unauthorized(error)
            403 -> HandoffUnlockResult.Invalid(error, retryAfter)
            409 -> HandoffUnlockResult.NotRequired
            429 -> HandoffUnlockResult.RateLimited(error, retryAfter)
            else -> HandoffUnlockResult.Failed(error)
        }
    }

    private fun parseObject(raw: String): JsonObject? =
        try {
            Json.parseToJsonElement(raw) as? JsonObject
        } catch (_: Throwable) {
            null
        }

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.long(name: String): Long? =
        (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    companion object {
        private const val TAG = "HandoffClient"
        const val SESSION_HEADER = "X-CG-Session"
        const val WEB_UI_SESSION_ERROR = "Web UI session required"
        const val DEFAULT_TIMEOUT_MS = 10_000L

        internal fun peerBaseUrl(host: String, port: Int): String =
            "http://${if (':' in host) "[$host]" else host}:$port"
    }
}
