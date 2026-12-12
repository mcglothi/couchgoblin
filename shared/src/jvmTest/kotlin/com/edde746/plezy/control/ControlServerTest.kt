package com.edde746.plezy.control

import io.ktor.network.selector.SelectorManager
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fork: the remote-control API's HTTP server, over a real loopback socket. */
class ControlServerTest {
    private fun call(port: Int, method: String, path: String, token: String?, body: String? = null, origin: String? = null): Pair<Int, String> {
        val connection = URI("http://127.0.0.1:$port$path").toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
        origin?.let { connection.setRequestProperty("Origin", it) }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.encodeToByteArray()) }
        }
        val status = connection.responseCode
        val text = (if (status < 400) connection.inputStream else connection.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
        return status to text
    }

    private fun <T> withServer(webUiEnabled: Boolean = false, block: (port: Int, seen: MutableList<ControlRequest>, server: ControlServer) -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val selector = SelectorManager(Dispatchers.IO)
        val seen = mutableListOf<ControlRequest>()
        val server = ControlServer(selector, scope, token = { "good-token" }, handle = { request ->
            seen += request
            if (request.path == "/echo") ControlResponse(200, request.body ?: "{}") else ControlResponse.error(404, "nope")
        }, port = 0, webUiEnabled = { webUiEnabled })
        return try {
            val port = runBlocking { server.open() }
            block(port, seen, server)
        } finally {
            server.close()
            selector.close()
            scope.cancel()
        }
    }

    @Test
    fun `failed tokens are limited per IP until the window expires`() = kotlinx.coroutines.runBlocking {
        var now = 0L
        val limiter = AuthRateLimiter(now = { now })
        repeat(10) {
            assertTrue(limiter.tryBegin("192.0.2.1"))
            limiter.finish("192.0.2.1", failed = true)
        }
        assertTrue(limiter.isBlocked("192.0.2.1"))
        assertFalse(limiter.tryBegin("192.0.2.1"))
        assertTrue(limiter.tryBegin("192.0.2.2"))
        limiter.finish("192.0.2.2", failed = false)
        now += 60_000
        assertFalse(limiter.isBlocked("192.0.2.1"))
        assertTrue(limiter.tryBegin("192.0.2.1"))
    }

    @Test
    fun `concurrent attempts from one IP are reserved before any token is checked`() = kotlinx.coroutines.runBlocking {
        val limiter = AuthRateLimiter(now = { 0L })
        // Ten connections in flight at once: the eleventh is refused before any of them settles.
        repeat(10) { assertTrue(limiter.tryBegin("192.0.2.1")) }
        assertFalse(limiter.tryBegin("192.0.2.1"))
        // Successes free their reservations.
        repeat(10) { limiter.finish("192.0.2.1", failed = false) }
        assertTrue(limiter.tryBegin("192.0.2.1"))
    }

    @Test
    fun `a flood of other IPs at capacity does not free a blocked IP`() = kotlinx.coroutines.runBlocking {
        val limiter = AuthRateLimiter(now = { 0L }, maxClients = 4)
        repeat(10) { limiter.tryBegin("10.0.0.1"); limiter.finish("10.0.0.1", failed = true) }
        for (i in 2..20) { limiter.tryBegin("10.0.0.$i"); limiter.finish("10.0.0.$i", failed = true) }
        assertTrue(limiter.isBlocked("10.0.0.1"))
    }

    @Test
    fun `a correct token is refused after ten failures from the same IP`(): Unit = withServer { port, seen, _ ->
        repeat(10) { assertEquals(401, call(port, "GET", "/echo", "wrong-$it").first) }
        val (status, body) = call(port, "GET", "/echo", "good-token")
        assertEquals(429, status)
        assertEquals("{\"error\":\"Too many attempts\"}", body)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `a request without the token is refused before the handler`() = withServer { port, seen, _ ->
        assertEquals(401, call(port, "GET", "/echo", null).first)
        assertEquals(401, call(port, "GET", "/echo", "wrong").first)
        assertTrue(seen.isEmpty())
        Unit
    }

    @Test
    fun `web configuration page is public but API routes still require a bearer token`(): Unit = withServer(webUiEnabled = true) { port, seen, _ ->
        val (status, page) = call(port, "GET", "/", null)
        assertEquals(200, status)
        assertTrue(page.contains("CouchGoblin"))
        assertTrue(page.contains("localStorage"))
        assertEquals(200, call(port, "GET", "/ui", null).first)
        assertEquals(401, call(port, "GET", "/status", null).first)
        assertTrue(seen.isEmpty())
        Unit
    }

    @Test fun `web configuration has defensive headers and a stable ETag`() {
        val first = ControlServer.webConfigResponse(true)
        assertEquals(200, first.status)
        assertTrue(first.headers["content-security-policy"]!!.contains("script-src 'unsafe-inline'"))
        assertEquals("nosniff", first.headers["x-content-type-options"])
        assertEquals("no-referrer", first.headers["referrer-policy"])
        assertEquals("DENY", first.headers["x-frame-options"])
        assertEquals(304, ControlServer.webConfigResponse(true, first.headers["etag"]).status)
    }

    @Test
    fun `web configuration page is gated while the API remains available`(): Unit = withServer { port, seen, _ ->
        assertEquals(404, call(port, "GET", "/", null).first)
        assertEquals(404, call(port, "GET", "/ui", null).first)
        assertEquals(200, call(port, "GET", "/echo", "good-token").first)
        assertTrue(seen.isNotEmpty())
    }

    @Test
    fun `CORS only permits private IPv4 web origins`() {
        assertTrue(ControlServer.isPrivateLanOrigin("http://10.0.0.7:48650"))
        assertTrue(ControlServer.isPrivateLanOrigin("http://172.16.2.9"))
        assertTrue(ControlServer.isPrivateLanOrigin("http://192.168.1.9:8080"))
        assertFalse(ControlServer.isPrivateLanOrigin("http://172.15.2.9"))
        assertFalse(ControlServer.isPrivateLanOrigin("http://8.8.8.8:48650"))
        assertFalse(ControlServer.isPrivateLanOrigin("https://192.168.1.9"))
    }

    /** Fork: provisioning has exactly the same bearer-token gate as playback and navigation. */
    @Test
    fun `connection provisioning without a token never reaches the handler`(): Unit = withServer { port, seen, _ ->
        assertEquals(401, call(port, "GET", "/connections", null).first)
        assertEquals(401, call(port, "GET", "/peers", null).first)
        assertEquals(401, call(port, "POST", "/connections", "wrong", "{}" ).first)
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `an authorized request reaches the handler with its body`() = withServer { port, seen, _ ->
        val (status, text) = call(port, "POST", "/echo", "good-token", """{"query":"parks"}""")
        assertEquals(200, status)
        assertEquals("""{"query":"parks"}""", text)
        assertEquals("POST", seen.single().method)
        assertEquals(404, call(port, "GET", "/missing", "good-token").first)
        Unit
    }

    @Test
    fun `a closed server refuses connections`() = withServer { port, _, server ->
        server.close()
        assertFailsWith<ConnectException> { call(port, "GET", "/echo", "good-token") }
        Unit
    }

    @Test
    fun `tokens compare equal only when identical`() {
        assertTrue(ControlServer.sameToken("abcd-efgh", "abcd-efgh"))
        assertFalse(ControlServer.sameToken("abcd-efgh", "abcd-efgi"))
        assertFalse(ControlServer.sameToken("abcd", "abcd-efgh"))
    }
}
