package com.edde746.plezy.monitoring

import com.edde746.plezy.net.readText
import com.edde746.plezy.strings.T
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.client.request.forms.FormDataContent
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Fork: typed, credential-free failures never forward HTTP bodies, URLs with keys, or exception text to the UI. */
internal enum class ServiceFailure { AUTH, FORBIDDEN, INVALID, HTTP, TIMEOUT, COMMAND, HANDSHAKE, REDIRECT }
internal class ServiceException(val failure: ServiceFailure, val code: Int? = null, val redirectHost: String? = null) : Exception("Service ${failure.name}")

/** Fork: bounded JSON reads and no redirects for API keys in queries or RPC credentials. */
internal class ServiceHttp(private val http: HttpClient, private val connection: ServiceConnection, private val dispatcher: CoroutineDispatcher) {
    private val unredirected = http.config { followRedirects = false }
    fun close() = unredirected.close()
    suspend fun request(path: String, query: Map<String, String> = emptyMap(), body: JsonObject? = null, session: String? = null): Pair<JsonObject?, String?> =
        withTimeoutOrNull(15_000) {
            var target = URLBuilder(if (path.isEmpty()) connection.url else "${connection.url}/$path").apply { query.forEach { (key, value) -> parameters.append(key, value) } }.buildString()
            repeat(MAX_REDIRECTS + 1) { attempt ->
            val result: Pair<JsonObject?, String?>? = unredirected.prepareRequest(target) {
                method = if (body == null) HttpMethod.Get else HttpMethod.Post
                expectSuccess = false
                if (connection.username.isNotEmpty()) basicAuth(connection.username, connection.password)
                session?.let { header("X-Transmission-Session-Id", it) }
                if (body != null) { contentType(ContentType.Application.Json); setBody(body.toString()) }
            }.execute { response ->
                val code = response.status.value
                if (code == 409) return@execute null to response.headers["X-Transmission-Session-Id"]
                when (code) {
                    401 -> throw ServiceException(ServiceFailure.AUTH)
                    403 -> throw ServiceException(ServiceFailure.FORBIDDEN)
                    in 300..399 -> {
                        val location = response.headers[HttpHeaders.Location] ?: throw ServiceException(ServiceFailure.INVALID)
                        val next = redirectTarget(target, location)
                        val oldHost = Url(target).host
                        // Preserve INVALID for existing callers while retaining a safe redirect host for the UI.
                        if (next.host != oldHost) throw ServiceException(ServiceFailure.INVALID, redirectHost = next.host)
                        if (attempt == MAX_REDIRECTS) throw ServiceException(ServiceFailure.INVALID)
                        target = next.toString()
                        return@execute null
                    }
                    !in 200..299 -> throw ServiceException(ServiceFailure.HTTP, code)
                }
                val text = response.readText(4 * 1024 * 1024) ?: throw ServiceException(ServiceFailure.INVALID)
                val json = withContext(dispatcher) {
                    try { Json.parseToJsonElement(text) as? JsonObject ?: throw ServiceException(ServiceFailure.INVALID) }
                    catch (e: kotlinx.serialization.SerializationException) { throw ServiceException(ServiceFailure.INVALID) }
                }
                json to null
            }
            if (result != null) return@withTimeoutOrNull result
            }
            throw ServiceException(ServiceFailure.INVALID)
        } ?: throw ServiceException(ServiceFailure.TIMEOUT)

    internal suspend fun exchange(path: String, query: Map<String, String> = emptyMap(), json: JsonElement? = null,
        form: Map<String, String>? = null, rawBody: Pair<String, ContentType>? = null,
        headers: Map<String, String> = emptyMap(), basicAuth: Boolean, expectAuthStatus: Boolean = true): ServiceResponse {
        require(listOfNotNull(json, form, rawBody).size <= 1)
        return withTimeoutOrNull(15_000) {
            val target = URLBuilder(if (path.isEmpty()) connection.url else "${connection.url}/$path").apply {
                query.forEach { (key, value) -> parameters.append(key, value) }
            }.buildString()
            unredirected.prepareRequest(target) {
                method = if (json == null && form == null && rawBody == null) HttpMethod.Get else HttpMethod.Post
                expectSuccess = false
                headers.forEach { (name, value) -> header(name, value) }
                if (basicAuth && connection.username.isNotEmpty()) basicAuth(connection.username, connection.password)
                when {
                    json != null -> { contentType(ContentType.Application.Json); setBody(json.toString()) }
                    form != null -> setBody(FormDataContent(Parameters.build { form.forEach { (key, value) -> append(key, value) } }))
                    rawBody != null -> { contentType(rawBody.second); setBody(rawBody.first) }
                }
            }.execute { response ->
                val code = response.status.value
                when (code) {
                    401 -> if (expectAuthStatus) throw ServiceException(ServiceFailure.AUTH)
                    403 -> if (expectAuthStatus) throw ServiceException(ServiceFailure.FORBIDDEN)
                }
                when {
                    code in 300..399 -> throw ServiceException(ServiceFailure.INVALID)
                    code !in 200..299 && code !in setOf(401, 403) -> throw ServiceException(ServiceFailure.HTTP, code)
                }
                val text = response.readText(4 * 1024 * 1024) ?: throw ServiceException(ServiceFailure.INVALID)
                ServiceResponse(code, text, response.headers)
            }
        } ?: throw ServiceException(ServiceFailure.TIMEOUT)
    }

    internal suspend fun parseJsonElement(text: String): JsonElement = withContext(dispatcher) {
        try { Json.parseToJsonElement(text) } catch (_: kotlinx.serialization.SerializationException) { throw ServiceException(ServiceFailure.INVALID) }
    }

    internal fun cookie(headers: Headers, name: String): String? {
        val header = headers.getAll(HttpHeaders.SetCookie)?.firstOrNull { it.substringBefore(';').substringBefore('=').trim() == name } ?: return null
        val parts = header.split(';')
        val value = parts.first().substringAfter('=', "")
        // Attributes (Path, HttpOnly, Partitioned, a trailing ';') are never sent back, so only the value is validated.
        return value.takeIf { it.isNotBlank() && it.length <= 512 && it.none(Char::isISOControl) && ';' !in it }
            ?: throw ServiceException(ServiceFailure.HANDSHAKE)
    }
}

private const val MAX_REDIRECTS = 2
private fun redirectTarget(current: String, location: String): Url {
    val base = Url(current)
    val preservedLocation = if ('?' in location || base.encodedQuery.isEmpty()) location else "$location?${base.encodedQuery}"
    if (preservedLocation.startsWith("http://", true) || preservedLocation.startsWith("https://", true)) return Url(preservedLocation)
    val origin = "${base.protocol.name}://${base.host}" + if (base.port != base.protocol.defaultPort) ":${base.port}" else ""
    return Url(if (preservedLocation.startsWith('/')) origin + preservedLocation else current.substringBeforeLast('/') + "/" + preservedLocation)
}

internal class ServiceResponse(val status: Int, val body: String, val headers: Headers)

/** Fork: reuse Arr's plain network diagnostics without ever interpolating remote error messages. */
fun serviceError(error: Exception, url: String, service: MonitorService): String {
    val serviceError = error as? ServiceException
    if (serviceError?.redirectHost != null) return "Redirected to ${serviceError.redirectHost} — this URL is behind a login page; use the service's direct address"
    if (serviceError == null && (error.message.orEmpty().contains("ssl", true) || error.message.orEmpty().contains("tls", true) || error.message.orEmpty().contains("handshake", true)))
        return "Secure connection failed — try http://"
    return when (serviceError?.failure) {
    ServiceFailure.AUTH -> if (service.credentials != ServiceCredentials.API_KEY) T.monitoring.loginRejected else T.arr.keyRejected
    ServiceFailure.FORBIDDEN -> if (service.credentials != ServiceCredentials.API_KEY) T.monitoring.hostRejected else T.arr.keyRejected
    ServiceFailure.INVALID -> T.monitoring.invalidResponse
    ServiceFailure.HTTP -> T.monitoring.httpError(serviceError?.code.toString())
    ServiceFailure.COMMAND -> T.monitoring.commandFailed
    ServiceFailure.HANDSHAKE -> T.monitoring.handshakeFailed
    ServiceFailure.REDIRECT -> "Redirected to another host — this URL is behind a login page; use the service's direct address"
    ServiceFailure.TIMEOUT, null -> T.arr.unreachable(Url(url).let { "${it.host}:${it.port}" })
    }
}
