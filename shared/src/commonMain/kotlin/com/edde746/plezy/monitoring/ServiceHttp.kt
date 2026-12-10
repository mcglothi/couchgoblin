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
internal enum class ServiceFailure { AUTH, FORBIDDEN, INVALID, HTTP, TIMEOUT, COMMAND, HANDSHAKE }
internal class ServiceException(val failure: ServiceFailure, val code: Int? = null) : Exception("Service ${failure.name}")

/** Fork: bounded JSON reads and no redirects for API keys in queries or RPC credentials. */
internal class ServiceHttp(private val http: HttpClient, private val connection: ServiceConnection, private val dispatcher: CoroutineDispatcher) {
    private val unredirected = http.config { followRedirects = false }
    fun close() = unredirected.close()
    suspend fun request(path: String, query: Map<String, String> = emptyMap(), body: JsonObject? = null, session: String? = null): Pair<JsonObject?, String?> =
        withTimeoutOrNull(15_000) {
            val target = URLBuilder(if (path.isEmpty()) connection.url else "${connection.url}/$path").apply { query.forEach { (key, value) -> parameters.append(key, value) } }.buildString()
            unredirected.prepareRequest(target) {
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
                    in 300..399 -> throw ServiceException(ServiceFailure.INVALID)
                    !in 200..299 -> throw ServiceException(ServiceFailure.HTTP, code)
                }
                val text = response.readText(4 * 1024 * 1024) ?: throw ServiceException(ServiceFailure.INVALID)
                val json = withContext(dispatcher) {
                    try { Json.parseToJsonElement(text) as? JsonObject ?: throw ServiceException(ServiceFailure.INVALID) }
                    catch (e: kotlinx.serialization.SerializationException) { throw ServiceException(ServiceFailure.INVALID) }
                }
                json to null
            }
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
        // Cookie attributes may follow the value, but a bare extra segment is an injection, not an attribute.
        if (parts.drop(1).any { attribute -> attribute.trim().isEmpty() || ('=' !in attribute && !attribute.trim().equals("secure", true) && !attribute.trim().equals("httponly", true)) })
            throw ServiceException(ServiceFailure.HANDSHAKE)
        return value.takeIf { it.isNotBlank() && it.length <= 512 && it.none(Char::isISOControl) && ';' !in it }
            ?: throw ServiceException(ServiceFailure.HANDSHAKE)
    }
}

internal class ServiceResponse(val status: Int, val body: String, val headers: Headers)

/** Fork: reuse Arr's plain network diagnostics without ever interpolating remote error messages. */
fun serviceError(error: Exception, url: String, service: MonitorService): String = when ((error as? ServiceException)?.failure) {
    ServiceFailure.AUTH -> if (service.credentials != ServiceCredentials.API_KEY) T.monitoring.loginRejected else T.arr.keyRejected
    ServiceFailure.FORBIDDEN -> if (service.credentials != ServiceCredentials.API_KEY) T.monitoring.hostRejected else T.arr.keyRejected
    ServiceFailure.INVALID -> T.monitoring.invalidResponse
    ServiceFailure.HTTP -> T.monitoring.httpError(error.code.toString())
    ServiceFailure.COMMAND -> T.monitoring.commandFailed
    ServiceFailure.HANDSHAKE -> T.monitoring.handshakeFailed
    ServiceFailure.TIMEOUT, null -> T.arr.unreachable(Url(url).let { "${it.host}:${it.port}" })
}
