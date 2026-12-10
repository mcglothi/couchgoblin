package com.edde746.plezy.monitoring

import com.edde746.plezy.net.readText
import com.edde746.plezy.strings.T
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.*
import io.ktor.http.*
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
}

/** Fork: reuse Arr's plain network diagnostics without ever interpolating remote error messages. */
fun serviceError(error: Exception, url: String, service: MonitorService): String = when ((error as? ServiceException)?.failure) {
    ServiceFailure.AUTH -> if (service == MonitorService.TRANSMISSION) T.monitoring.loginRejected else T.arr.keyRejected
    ServiceFailure.FORBIDDEN -> if (service == MonitorService.TRANSMISSION) T.monitoring.hostRejected else T.arr.keyRejected
    ServiceFailure.INVALID -> T.monitoring.invalidResponse
    ServiceFailure.HTTP -> T.monitoring.httpError(error.code.toString())
    ServiceFailure.COMMAND -> T.monitoring.commandFailed
    ServiceFailure.HANDSHAKE -> T.monitoring.handshakeFailed
    ServiceFailure.TIMEOUT, null -> T.arr.unreachable(Url(url).let { "${it.host}:${it.port}" })
}
