package com.edde746.plezy.monitoring

import com.edde746.plezy.backend.net.MockServer
import com.edde746.plezy.backend.net.respondJson
import com.edde746.plezy.presentation.monitoring.MonitorStore
import com.edde746.plezy.secrets.MemorySecretStore
import com.edde746.plezy.strings.T
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

/** Fork: synthetic hosts and MockEngine only; these tests must never contact a real download or Plex server. */
@OptIn(ExperimentalCoroutinesApi::class)
class MonitoringTest {
    private val sabQueue = """{"queue":{"paused":false,"kbpersec":"2048","slots":[{"nzo_id":"job-1","filename":"Episode","status":"Downloading","mb":"100","mbleft":"25","timeleft":"0:00:12"},{"nzo_id":"job-2","filename":"Waiting","status":"Paused","mb":"0","percentage":"NaN"}]}}"""
    private val sabHistory = """{"history":{"slots":[{"nzo_id":"done","name":"Movie","status":"Completed"},{"nzo_id":"failed","name":"Failed","status":"Failed"}]}}"""
    private val torrents = """{"result":"success","arguments":{"torrents":[{"id":7,"name":"Movie","rateDownload":1048576,"eta":125,"percentDone":0.25,"status":4,"leftUntilDone":3000},{"id":8,"name":"Stopped","rateDownload":0,"eta":-1,"percentDone":2,"status":0}]}}"""
    private fun jsonBody(request: io.ktor.client.request.HttpRequestData) = Json.parseToJsonElement((request.body as TextContent).text).jsonObject

    @Test fun `connections normalize bare hosts keep proxy paths and isolate profiles and services`(): Unit = runTest {
        val secrets = MemorySecretStore()
        val connections = ServiceConnections(secrets, "one")
        val value = ServiceConnection("sab.example:8080/proxy/", "test-api-key")
        connections.put(MonitorService.SABNZBD, value)
        assertEquals("http://sab.example:8080/proxy", connections.get(MonitorService.SABNZBD)?.url)
        assertEquals("test-api-key", connections.get(MonitorService.SABNZBD)?.apiKey)
        assertNull(ServiceConnections(secrets, "two").get(MonitorService.SABNZBD))
        assertNull(connections.get(MonitorService.TAUTULLI))
        connections.put(MonitorService.TRANSMISSION, ServiceConnection("transmission.example:9091", username = "test-user", password = "test-password"))
        assertEquals("test-password", connections.get(MonitorService.TRANSMISSION)?.password)
        assertFalse(value.toString().contains("test-api-key"))
        assertFalse(connections.get(MonitorService.TRANSMISSION).toString().contains("test-password"))
        connections.delete(MonitorService.SABNZBD)
        assertNull(connections.get(MonitorService.SABNZBD))
        assertNotNull(connections.get(MonitorService.TRANSMISSION))
    }

    @Test fun `invalid credentials and URLs are rejected before storing`() {
        for (url in listOf("file:///test", "https://user:password@sab.example", "https://sab.example?apikey=secret", "https://sab.example#part")) {
            assertFailsWith<IllegalArgumentException> { ServiceConnection(url, "key") }
        }
        assertFailsWith<IllegalArgumentException> { ServiceConnection("sab.example", " ").validate(MonitorService.SABNZBD) }
        assertFailsWith<IllegalArgumentException> { ServiceConnection("tautulli.example").validate(MonitorService.TAUTULLI) }
        assertFailsWith<IllegalArgumentException> { ServiceConnection("transmission.example", password = "orphan-password").validate(MonitorService.TRANSMISSION) }
        assertFailsWith<IllegalArgumentException> { ServiceConnection("transmission.example", username = "user:name") }
        assertFailsWith<IllegalArgumentException> { ServiceConnection("sab.example", "key\nheader") }
        ServiceConnection("transmission.example").validate(MonitorService.TRANSMISSION)
    }

    @Test fun `SAB queue maps byte weighted progress speed ETA and size while history filters completed`(): Unit = runTest {
        val server = MockServer(this) { req ->
            assertEquals("/proxy/api", req.url.encodedPath)
            assertEquals("test-key", req.url.parameters["apikey"])
            assertEquals("json", req.url.parameters["output"])
            if (req.url.parameters["mode"] == "history") {
                assertEquals("25", req.url.parameters["limit"]); respondJson(sabHistory)
            } else respondJson(sabQueue)
        }
        val client = DownloadClient(server.http, ServiceConnection("sab.example/proxy", "test-key"), MonitorService.SABNZBD, UnconfinedTestDispatcher(testScheduler))
        val queue = client.queue()
        assertEquals(2L * 1024 * 1024, queue.bytesPerSecond)
        assertEquals(false, queue.paused)
        assertEquals(.75f, queue.items[0].progress)
        assertEquals(25L * 1024 * 1024, queue.items[0].bytesLeft)
        assertEquals("0:00:12", queue.items[0].eta)
        assertEquals(queue.bytesPerSecond, queue.items[0].bytesPerSecond)
        assertTrue(queue.items[1].paused)
        assertNull(queue.items[1].progress)
        assertEquals(listOf("Movie"), client.history().map { it.name })
        client.close(); server.http.close()
    }

    @Test fun `SAB queue and item pause resume use distinct commands`(): Unit = runTest {
        val server = MockServer(this) { respondJson("""{"status":true}""") }
        val client = DownloadClient(server.http, ServiceConnection("sab.example", "test-key"), MonitorService.SABNZBD, UnconfinedTestDispatcher(testScheduler))
        client.setPaused(null, true); client.setPaused(null, false)
        client.setPaused("job &1", true); client.setPaused("job &1", false)
        val query = server.requests.map { it.url.parameters }
        assertEquals(listOf("pause", "resume", "queue", "queue"), query.map { it["mode"] })
        assertEquals(listOf(null, null, "pause", "resume"), query.map { it["name"] })
        assertEquals(listOf(null, null, "job &1", "job &1"), query.map { it["value"] })
        client.close(); server.http.close()
    }

    @Test fun `SAB test probes version and then verifies authenticated queue access`(): Unit = runTest {
        val modes = mutableListOf<String?>()
        val server = MockServer(this) { req ->
            modes += req.url.parameters["mode"]
            respondJson(if (req.url.parameters["mode"] == "version") """{"version":"4.3.0"}""" else sabQueue)
        }
        val client = DownloadClient(server.http, ServiceConnection("sab.example", "test-key"), MonitorService.SABNZBD, UnconfinedTestDispatcher(testScheduler))
        client.test()
        assertEquals(listOf<String?>("version", "queue"), modes)
        client.close(); server.http.close()
    }

    @Test fun `Transmission renews session sends basic auth and pauses only the selected torrent`(): Unit = runTest {
        var required = "first-session"
        val server = MockServer(this) { req ->
            assertEquals("/proxy/transmission/rpc", req.url.encodedPath)
            assertEquals(HttpMethod.Post, req.method)
            assertEquals("Basic dXNlcjpwYXNz", req.headers[HttpHeaders.Authorization])
            assertNull(req.url.parameters["apikey"])
            if (req.headers["X-Transmission-Session-Id"] != required) respond("", HttpStatusCode.Conflict, headersOf("X-Transmission-Session-Id", required))
            else {
                val body = jsonBody(req)
                if (body["method"]?.jsonPrimitive?.content == "torrent-get") {
                    val fields = body["arguments"]!!.jsonObject["fields"]!!.jsonArray.map { it.jsonPrimitive.content }
                    assertTrue(fields.containsAll(listOf("rateDownload", "eta", "percentDone", "status")))
                    respondJson(torrents)
                } else {
                    assertEquals(listOf(7), body["arguments"]!!.jsonObject["ids"]!!.jsonArray.map { it.jsonPrimitive.int })
                    respondJson("""{"result":"success","arguments":{}}""")
                }
            }
        }
        val client = DownloadClient(server.http, ServiceConnection("transmission.example/proxy", username = "user", password = "pass"), MonitorService.TRANSMISSION, UnconfinedTestDispatcher(testScheduler))
        val queue = client.queue()
        assertEquals(1048576, queue.bytesPerSecond)
        assertEquals(.25f, queue.items[0].progress)
        assertEquals("0:02:05", queue.items[0].eta)
        assertNull(queue.items[1].eta)
        assertTrue(queue.items[1].paused)
        assertEquals(1f, queue.items[1].progress)
        required = "renewed-session"
        client.setPaused("7", true); client.setPaused("7", false)
        assertEquals(listOf("torrent-get", "torrent-get", "torrent-stop", "torrent-stop", "torrent-start"), server.requests.map { jsonBody(it)["method"]!!.jsonPrimitive.content })
        assertEquals(jsonBody(server.requests[0]), jsonBody(server.requests[1]))
        client.close(); server.http.close()
    }

    @Test fun `Transmission accepts full RPC paths and optional authentication and bounds failed handshakes`(): Unit = runTest {
        val server = MockServer(this) { req ->
            assertEquals("/custom/rpc", req.url.encodedPath)
            assertNull(req.headers[HttpHeaders.Authorization])
            respond("", HttpStatusCode.Conflict, headersOf("X-Transmission-Session-Id", "again"))
        }
        val client = DownloadClient(server.http, ServiceConnection("transmission.example/custom/rpc"), MonitorService.TRANSMISSION, UnconfinedTestDispatcher(testScheduler))
        val error = assertFailsWith<ServiceException> { client.queue() }
        assertEquals(ServiceFailure.HANDSHAKE, error.failure)
        assertEquals(3, server.requests.size)
        client.close(); server.http.close()
    }

    @Test fun `Tautulli reads only activity and preserves stream details and bandwidth units`(): Unit = runTest {
        val server = MockServer(this) { req ->
            assertEquals("/proxy/api/v2", req.url.encodedPath)
            assertEquals(HttpMethod.Get, req.method)
            assertEquals("get_activity", req.url.parameters["cmd"])
            assertEquals("test-key", req.url.parameters["apikey"])
            respondJson("""{"response":{"result":"success","data":{"total_bandwidth":"9000","sessions":[{"session_key":"1","friendly_name":"Alice","user":"login","full_title":"Show - Episode","player":"Shield","transcode_decision":"direct play","quality_profile":"Original","bandwidth":"6000"},{"session_key":"2","user":"Bob","title":"Movie","player":"Browser","transcode_decision":"transcode","video_decision":"transcode","video_codec":"hevc","stream_video_codec":"h264","quality_profile":"3 Mbps 720p","bandwidth":3000}]}}}""")
        }
        val client = TautulliClient(server.http, ServiceConnection("tautulli.example/proxy", "test-key"), UnconfinedTestDispatcher(testScheduler))
        val activity = client.activity()
        assertEquals(9000, activity.bandwidthKbps)
        assertEquals("Alice", activity.sessions[0].user)
        assertEquals("Show - Episode", activity.sessions[0].title)
        assertEquals("Shield", activity.sessions[0].player)
        assertEquals(T.monitoring.directPlay, activity.sessions[0].decision)
        assertNull(activity.sessions[0].reason)
        assertEquals(T.monitoring.transcode, activity.sessions[1].decision)
        assertTrue(activity.sessions[1].reason!!.contains("hevc → h264"))
        assertTrue(activity.sessions[1].reason!!.contains("exact reason"))
        assertEquals("3 Mbps 720p", activity.sessions[1].quality)
        assertEquals(3000, activity.sessions[1].bandwidthKbps)
        client.close(); server.http.close()
    }

    @Test fun `Tautulli uses explicit reasons when supplied and does not invent missing ones`(): Unit = runTest {
        val server = MockServer(this) { respondJson("""{"response":{"result":"success","data":{"sessions":[{"session_key":"1","transcode_decision":"copy"},{"session_key":"2","transcode_decision":"transcode","transcode_reason":"Client bandwidth limit","bandwidth":"1200"}]}}}""") }
        val client = TautulliClient(server.http, ServiceConnection("tautulli.example", "test-key"), UnconfinedTestDispatcher(testScheduler))
        val activity = client.activity()
        assertEquals(T.monitoring.reasonUnavailable, activity.sessions[0].reason)
        assertEquals(T.monitoring.directStream, activity.sessions[0].decision)
        assertEquals("Client bandwidth limit", activity.sessions[1].reason)
        assertEquals(1200, activity.bandwidthKbps)
        client.close(); server.http.close()
    }

    @Test fun `errors identify rejected keys credentials HTTP failures and malformed responses without server bodies`(): Unit = runTest {
        for ((code, body, expected) in listOf(
            Triple(401, "test-key", T.arr.keyRejected),
            Triple(200, """{"status":false,"error":"API Key Incorrect test-key"}""", T.arr.keyRejected),
            Triple(200, "<html>test-key</html>", T.monitoring.invalidResponse),
            Triple(503, "test-key", T.monitoring.httpError("503")),
        )) {
            val server = MockServer(this) { respond(body, HttpStatusCode.fromValue(code)) }
            val client = DownloadClient(server.http, ServiceConnection("sab.example:8080", "test-key"), MonitorService.SABNZBD, UnconfinedTestDispatcher(testScheduler))
            val error = assertFailsWith<Exception> { client.queue() }
            val message = serviceError(error, "http://sab.example:8080", MonitorService.SABNZBD)
            assertEquals(expected, message)
            assertFalse(message.contains("test-key"))
            client.close(); server.http.close()
        }
        assertEquals(T.monitoring.loginRejected, serviceError(ServiceException(ServiceFailure.AUTH), "http://transmission.example", MonitorService.TRANSMISSION))
        assertEquals(T.monitoring.hostRejected, serviceError(ServiceException(ServiceFailure.FORBIDDEN), "http://transmission.example", MonitorService.TRANSMISSION))
    }

    @Test fun `redirects never forward API queries basic auth or session IDs`(): Unit = runTest {
        val server = MockServer(this) { req ->
            assertEquals("sab.example", req.url.host)
            respond("", HttpStatusCode.Found, headersOf("Location", "https://other.example/api?apikey=test-key"))
        }
        val client = DownloadClient(server.http, ServiceConnection("sab.example", "test-key"), MonitorService.SABNZBD, UnconfinedTestDispatcher(testScheduler))
        assertEquals(ServiceFailure.INVALID, assertFailsWith<ServiceException> { client.queue() }.failure)
        assertEquals(1, server.requests.size)
        client.close(); server.http.close()
    }

    @Test fun `same host redirects retain the API request but cross host redirects are diagnosed safely`(): Unit = runTest {
        val server = MockServer(this) { req ->
            if (req.url.encodedPath == "/api") respond("", HttpStatusCode.PermanentRedirect, headersOf(HttpHeaders.Location, "/api/"))
            else {
                assertEquals("sab.example", req.url.host)
                assertEquals("test-key", req.url.parameters["apikey"])
                respondJson(sabQueue)
            }
        }
        val client = DownloadClient(server.http, ServiceConnection("sab.example/api", "test-key"), MonitorService.SABNZBD, UnconfinedTestDispatcher(testScheduler))
        assertEquals(2, client.queue().items.size)
        client.close(); server.http.close()
    }

    @Test fun `one client and a history error cannot hide another live queue`(): Unit = runTest {
        val connections = ServiceConnections(MemorySecretStore(), "profile")
        connections.put(MonitorService.SABNZBD, ServiceConnection("sab.example", "test-key"))
        connections.put(MonitorService.TRANSMISSION, ServiceConnection("transmission.example"))
        val server = MockServer(this) { req ->
            when {
                req.url.host == "transmission.example" -> respond("", HttpStatusCode.Unauthorized)
                req.url.parameters["mode"] == "history" -> respond("test-key", HttpStatusCode.ServiceUnavailable)
                else -> respondJson(sabQueue)
            }
        }
        val store = MonitorStore(connections, server.http, backgroundScope, MonitorService.downloadClients, dispatcher = UnconfinedTestDispatcher(testScheduler))
        store.refresh().join()
        val rows = store.state.value.rows
        assertEquals("Episode", rows[0].queue?.items?.first()?.name)
        assertNull(rows[0].error)
        assertEquals(T.monitoring.httpError("503"), rows[0].historyError)
        assertEquals(T.monitoring.loginRejected, rows[1].error)
        assertNull(rows[1].queue)
        store.close(); server.http.close()
    }

    @Test fun `polling runs only while visible and cancels in flight work when backgrounded or tab closes`(): Unit = runTest {
        val connections = ServiceConnections(MemorySecretStore(), "profile")
        connections.put(MonitorService.SABNZBD, ServiceConnection("sab.example", "test-key"))
        val visible = MutableStateFlow(false)
        var slow = false
        var cancellations = 0
        val server = MockServer(this) { req ->
            if (slow) try { awaitCancellation() } finally { cancellations++ }
            respondJson(if (req.url.parameters["mode"] == "history") sabHistory else sabQueue)
        }
        val store = MonitorStore(connections, server.http, backgroundScope, listOf(MonitorService.SABNZBD), visible, UnconfinedTestDispatcher(testScheduler))
        val polling = backgroundScope.launch { store.pollWhileVisible() }
        runCurrent(); assertEquals(0, server.requests.size)
        visible.value = true; runCurrent(); assertEquals(2, server.requests.size)
        advanceTimeBy(5_000); runCurrent(); assertEquals(4, server.requests.size)
        slow = true
        advanceTimeBy(5_000); runCurrent(); assertEquals(6, server.requests.size)
        visible.value = false; runCurrent(); assertEquals(2, cancellations)
        advanceTimeBy(20_000); runCurrent(); assertEquals(6, server.requests.size)
        visible.value = true; runCurrent(); assertEquals(8, server.requests.size)
        polling.cancelAndJoin(); runCurrent(); assertEquals(4, cancellations)
        advanceTimeBy(20_000); runCurrent(); assertEquals(8, server.requests.size)
        store.close(); server.http.close()
    }

    @Test fun `timeouts name host and port and replacing an unreachable connection interrupts the read`(): Unit = runTest {
        val connections = ServiceConnections(MemorySecretStore(), "profile")
        connections.put(MonitorService.SABNZBD, ServiceConnection("unreachable.example:8080", "test-key"))
        val server = MockServer(this) { req ->
            if (req.url.host == "unreachable.example") delay(20_000)
            respondJson(if (req.url.parameters["mode"] == "history") sabHistory else sabQueue)
        }
        val store = MonitorStore(connections, server.http, backgroundScope, listOf(MonitorService.SABNZBD), dispatcher = UnconfinedTestDispatcher(testScheduler))
        store.refresh().join()
        assertEquals(T.arr.unreachable("unreachable.example:8080"), store.state.value.rows[0].error)
        store.refresh(); runCurrent()
        store.connect(MonitorService.SABNZBD, "fixed.example", "replacement-key")
        runCurrent()
        assertEquals("http://fixed.example", connections.get(MonitorService.SABNZBD)?.url)
        store.refresh().join()
        assertNull(store.state.value.rows[0].error)
        store.close(); server.http.close()
    }

    @Test fun `Tautulli API error and empty activity settle clearly`(): Unit = runTest {
        var reject = true
        val server = MockServer(this) {
            respondJson(if (reject) """{"response":{"result":"error","message":"Invalid apikey test-key","data":{}}}""" else """{"response":{"result":"success","data":{"sessions":[],"total_bandwidth":0}}}""")
        }
        val client = TautulliClient(server.http, ServiceConnection("tautulli.example", "test-key"), UnconfinedTestDispatcher(testScheduler))
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.activity() }.failure)
        reject = false
        assertEquals(StreamingActivity(emptyList(), 0), client.activity())
        client.close(); server.http.close()
    }

    @Test fun `Tautulli accepts a configured api v2 base and missing sessions`() = runTest {
        val commands = mutableListOf<String?>()
        val server = MockServer(this) { req ->
            assertEquals("/api/v2", req.url.encodedPath)
            commands += req.url.parameters["cmd"]
            respondJson("""{"response":{"result":"success","data":{}}}""")
        }
        val client = TautulliClient(server.http, ServiceConnection("tautulli.example/api/v2", "test-key"), UnconfinedTestDispatcher(testScheduler))
        client.test()
        assertEquals(StreamingActivity(emptyList(), 0), client.activity())
        assertEquals(listOf<String?>("get_tautulli_info", "get_activity"), commands)
        client.close(); server.http.close()
    }
}
