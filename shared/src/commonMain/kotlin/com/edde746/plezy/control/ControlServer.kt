package com.edde746.plezy.control

import kotlinx.coroutines.IO
import com.edde746.plezy.cast.WebSocketWire
import com.edde746.plezy.log.Log
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.network.sockets.port
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.writeStringUtf8
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Fork: one request to the control API: [path] without its query, [body] the JSON sent (null without one). */
data class ControlRequest(val method: String, val path: String, val body: String?)

/** Fork: the control API's answer: [status] and a JSON [body]. */
data class ControlResponse(val status: Int, val body: String, val contentType: String = "application/json", val headers: Map<String, String> = emptyMap(), internal val bodyBytes: ByteArray? = null) {
    companion object {
        fun error(status: Int, message: String) = ControlResponse(status, """{"error":${kotlinx.serialization.json.JsonPrimitive(message)}}""")
    }
}

/**
 * Fork: the remote-control API's HTTP server: JSON over plain HTTP/1.1 on the LAN, one request per connection. Every
 * API request carries `Authorization: Bearer <token>` ([token]); a missing or wrong one is 401 and never reaches
 * [handle]. `GET /` and `GET /ui` are the deliberately public, static pairing page; it keeps the token in the URL
 * fragment, which browsers do not send to the server. Connections are capped as the cast server's are. Off unless
 * [open] is called.
 */
class ControlServer(
    private val selector: SelectorManager,
    private val scope: CoroutineScope,
    private val token: suspend () -> String?,
    private val handle: suspend (ControlRequest) -> ControlResponse,
    private val port: Int = PORT,
    private val webUiEnabled: suspend () -> Boolean = { false },
    /** Optional web-manager second factor. Kept at the HTTP boundary so no protected route can forget it. */
    private val webUiSessions: WebUiSessionGate? = null,
    private val webUiLockActive: suspend () -> Boolean = { false },
    private val authRateLimiter: AuthRateLimiter = AuthRateLimiter(now = { kotlin.time.Clock.System.now().toEpochMilliseconds() }),
) {
    private var server: ServerSocket? = null
    private var acceptJob: Job? = null
    private val connections = Semaphore(MAX_CONNECTIONS)

    /** The port listened on, null while closed. */
    var boundPort: Int? = null
        private set

    /** Listens on [port] (else a free one); returns the port. */
    suspend fun open(): Int {
        close()
        // Plain HTTP on every interface, protected only by the bearer token; LAN use only.
        // A requested port is part of the pairing address. Never silently substitute a different one.
        val bound = aSocket(selector).tcp().bind("0.0.0.0", port) { reuseAddress = true }
        server = bound
        boundPort = bound.port
        acceptJob = scope.launch(Dispatchers.IO) {
            while (true) {
                val socket = try {
                    bound.accept()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (server === bound) Log.w(TAG, e) { "Accept failed" }
                    return@launch
                }
                launch(Dispatchers.IO) { serve(socket) }
            }
        }
        return bound.port
    }

    fun close() {
        acceptJob?.cancel()
        acceptJob = null
        server?.close()
        server = null
        boundPort = null
    }

    private suspend fun serve(socket: Socket) {
        if (!connections.tryAcquire()) return socket.close()
        try {
            val input = socket.openReadChannel()
            val output = socket.openWriteChannel(autoFlush = false)
            val head = withTimeoutOrNull(READ_TIMEOUT_MS) { WebSocketWire.readRequest(input) } ?: return
            val origin = head.headers["origin"]
            if (head.method == "OPTIONS") return write(output, withCors(preflight(origin), origin))
            if (isPublicUiRequest(head.method, head.path)) return write(output, withCors(webConfigResponse(webUiEnabled(), head.headers["if-none-match"]), origin))
            val source = WebSocketWire.ipOf(socket.remoteAddress)
            if (!authRateLimiter.tryBegin(source)) return write(output, withCors(ControlResponse.error(429, "Too many attempts"), origin))
            val authorized = try {
                val expected = token()
                val given = head.headers["authorization"]?.removePrefix("Bearer ")?.trim()
                !expected.isNullOrEmpty() && given != null && sameToken(given, expected)
            } catch (e: Throwable) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { authRateLimiter.finish(source, failed = false) }
                throw e
            }
            authRateLimiter.finish(source, failed = !authorized)
            if (!authorized) return write(output, withCors(ControlResponse.error(401, "Missing or wrong token"), origin))
            if (head.method == "POST" && head.path == "/ui/unlock") {
                val length = head.headers["content-length"]?.toIntOrNull() ?: 0
                if (length !in 1..MAX_BODY) return write(output, withCors(ControlResponse.error(400, "pin or password is required"), origin))
                val body = withTimeoutOrNull(READ_TIMEOUT_MS) { input.readByteArray(length).decodeToString() } ?: return
                val values = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
                    ?: return write(output, withCors(ControlResponse.error(400, "Body must be a JSON object"), origin))
                val pin = values["pin"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                val password = values["password"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                val gate = webUiSessions ?: return write(output, withCors(ControlResponse.error(404, "Web UI lock is unavailable"), origin))
                val answer = gate.unlock(source, pin, password)
                val response = when (answer) {
                    is WebUiSessionGate.Result.Granted -> ControlResponse(200, "{\"session\":\"${answer.session}\",\"expiresAt\":${answer.expiresAt}}")
                    is WebUiSessionGate.Result.Invalid -> ControlResponse(403, "{\"error\":\"Incorrect credential\",\"retryAfterSeconds\":${answer.retryAfterSeconds}}")
                    is WebUiSessionGate.Result.Backoff -> ControlResponse(429, "{\"error\":\"Try again later\",\"retryAfterSeconds\":${answer.retryAfterSeconds}}")
                    is WebUiSessionGate.Result.Locked -> ControlResponse(429, "{\"error\":\"Too many attempts\",\"retryAfterSeconds\":${answer.retryAfterSeconds}}")
                    WebUiSessionGate.Result.NotRequired -> ControlResponse.error(409, "No web UI session is required")
                }
                return write(output, withCors(response, origin))
            }
            val sensitiveRoute = isTvPinProtectedRoute(head.path) || isWebUiSecurityRoute(head.path)
            val sessionRequired = webUiLockActive() || (sensitiveRoute && (webUiSessions?.requiresSensitiveSession() ?: false))
            val sessionAllowed = if (sensitiveRoute) webUiSessions?.allowsSensitive(head.headers["x-cg-session"]) else webUiSessions?.allows(head.headers["x-cg-session"])
            if (sessionRequired && sessionAllowed != true)
                return write(output, withCors(ControlResponse.error(403, "Web UI session required"), origin))
            val length = head.headers["content-length"]?.toIntOrNull() ?: 0
            if (length < 0 || length > MAX_BODY) return write(output, withCors(ControlResponse.error(413, "Body too large"), origin))
            val body = if (length > 0) withTimeoutOrNull(READ_TIMEOUT_MS) { input.readByteArray(length).decodeToString() } ?: return else null
            val response = try {
                handle(ControlRequest(head.method, head.path, body))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, e) { "Control request ${head.method} ${head.path} failed" }
                ControlResponse.error(500, "Request failed")
            }
            write(output, withCors(response, origin))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, e) { "A control connection failed" }
        } finally {
            connections.release()
            socket.close()
        }
    }

    private suspend fun write(output: ByteWriteChannel, response: ControlResponse) {
        val bytes = response.bodyBytes ?: response.body.encodeToByteArray()
        val extra = response.headers.entries.joinToString("") { (name, value) -> "$name: $value\r\n" }
        output.writeStringUtf8("HTTP/1.1 ${response.status} ${reason(response.status)}\r\ncontent-type: ${response.contentType}\r\n$extra" +
            "content-length: ${bytes.size}\r\nconnection: close\r\n\r\n")
        output.writeFully(bytes)
        output.flush()
    }

    private fun withCors(response: ControlResponse, origin: String?): ControlResponse =
        if (isPrivateLanOrigin(origin)) response.copy(headers = response.headers + corsHeaders(origin!!)) else response

    companion object {
        const val PORT: Int = 48650
        // Fork: DNS-SD service type advertised by the CouchGoblin remote-control API.
        const val SERVICE_TYPE: String = "_couchgoblin._tcp"
        private const val TAG = "ControlServer"
        private const val MAX_CONNECTIONS = 16
        private const val MAX_BODY = 64 * 1024
        private const val READ_TIMEOUT_MS = 10_000L

        /** Compares in time independent of where they differ. */
        internal fun sameToken(a: String, b: String): Boolean {
            val x = a.encodeToByteArray()
            val y = b.encodeToByteArray()
            var diff = x.size xor y.size
            for (i in 0 until maxOf(x.size, y.size)) diff = diff or ((x.getOrElse(i) { 0 }.toInt()) xor (y.getOrElse(i) { 0 }.toInt()))
            return diff == 0
        }

        private fun reason(status: Int) = when (status) {
            200 -> "OK"
            304 -> "Not Modified"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            409 -> "Conflict"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            // Fork: upstream media server failures during handoff or sync.
            502 -> "Bad Gateway"
            else -> "Error"
        }

        internal fun isPublicUiRequest(method: String, path: String): Boolean =
            method == "GET" && (path == "/" || path == "/ui")

        /** TV PIN-sensitive routes are never opened merely by turning the web lock setting off. */
        internal fun isTvPinProtectedRoute(path: String): Boolean =
            path == "/lock" || path.startsWith("/lock/") || path == "/profiles" || path.startsWith("/profiles/")

        /** Changing web credentials is never allowed from a bearer token alone. */
        internal fun isWebUiSecurityRoute(path: String): Boolean =
            path == "/web-ui/password" || path == "/web-ui/sessions/revoke"

        private data class WebConfigAsset(val body: String, val bytes: ByteArray, val etag: String)
        private val webConfigAsset: WebConfigAsset? by lazy { webConfigHtml()?.let { WebConfigAsset(it, it.encodeToByteArray(), "\"${it.hashCode().toUInt().toString(16)}\"") } }
        internal fun webConfigResponse(enabled: Boolean, ifNoneMatch: String? = null): ControlResponse = if (!enabled) ControlResponse.error(404, "Web configuration is disabled") else webConfigAsset?.let { asset ->
            val headers = mapOf("cache-control" to "max-age=300", "etag" to asset.etag) + webSecurityHeaders
            if (ifNoneMatch?.split(',')?.any { it.trim() == asset.etag } == true) ControlResponse(304, "", "text/html; charset=utf-8", headers)
            else ControlResponse(200, asset.body, "text/html; charset=utf-8", headers, asset.bytes)
        } ?: ControlResponse.error(404, "Web configuration is unavailable")

        private val webSecurityHeaders = mapOf(
            "content-security-policy" to "default-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'; img-src 'self' data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self' http:",
            "x-content-type-options" to "nosniff", "referrer-policy" to "no-referrer", "x-frame-options" to "DENY",
        )

        internal fun isPrivateLanOrigin(origin: String?): Boolean {
            val match = origin?.let { Regex("^http://(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})(?::\\d{1,5})?$").matchEntire(it) } ?: return false
            val octets = match.groupValues[1].split('.').map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            return octets[0] == 10 || (octets[0] == 172 && octets[1] in 16..31) || (octets[0] == 192 && octets[1] == 168)
        }

        private fun corsHeaders(origin: String) = mapOf(
            "access-control-allow-origin" to origin,
            "access-control-allow-methods" to "GET, POST, OPTIONS",
            "access-control-allow-headers" to "Authorization, Content-Type, X-CG-Session",
            "access-control-max-age" to "600",
            "vary" to "Origin",
        )

        private fun preflight(origin: String?): ControlResponse = if (!isPrivateLanOrigin(origin))
            ControlResponse.error(403, "Cross-device origin is not a private LAN IPv4 address")
        else ControlResponse(200, "", headers = corsHeaders(origin!!))

    }
}
