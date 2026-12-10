package com.edde746.plezy.monitoring

import com.edde746.plezy.backend.net.MockServer
import com.edde746.plezy.backend.net.respondJson
import com.edde746.plezy.presentation.monitoring.MonitorStore
import com.edde746.plezy.secrets.MemorySecretStore
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadClientSkeletonTest {
    private fun json(request: HttpRequestData) = Json.parseToJsonElement((request.body as io.ktor.http.content.TextContent).text)

    @Test fun `SAB remove sends optional file deletion`() = runTest {
        val server = MockServer(this) { respondJson("""{"status":true}""") }
        val client = DownloadClient(server.http, ServiceConnection("sab.example", "key"), MonitorService.SABNZBD, UnconfinedTestDispatcher(testScheduler))
        client.remove("job 1", false); client.remove("job 2", true)
        assertEquals(listOf("delete", "delete"), server.requests.map { it.url.parameters["name"] })
        assertEquals(listOf(null, "1"), server.requests.map { it.url.parameters["del_files"] })
        client.close(); server.http.close()
    }

    @Test fun `Transmission remove uses legacy RPC argument`() = runTest {
        val session = "id"
        val server = MockServer(this) { req ->
            if (req.headers["X-Transmission-Session-Id"] != session) respond("", HttpStatusCode.Conflict, headersOf("X-Transmission-Session-Id", session))
            else respondJson("""{"result":"success","arguments":{}}""")
        }
        val client = DownloadClient(server.http, ServiceConnection("transmission.example"), MonitorService.TRANSMISSION, UnconfinedTestDispatcher(testScheduler))
        client.remove("7", true)
        val body = json(server.requests.last()).jsonObject
        assertEquals("torrent-remove", body["method"]!!.jsonPrimitive.content)
        assertEquals(true, body["arguments"]!!.jsonObject["delete-local-data"]!!.jsonPrimitive.boolean)
        client.close(); server.http.close()
    }

    @Test fun `credential modes validate each new client`() {
        ServiceConnection("nzbget.example").validate(MonitorService.NZBGET)
        ServiceConnection("rtorrent.example", username = "u", password = "p").validate(MonitorService.RTORRENT)
        assertFailsWith<IllegalArgumentException> { ServiceConnection("nzbget.example", password = "p").validate(MonitorService.NZBGET) }
        assertFailsWith<IllegalArgumentException> { ServiceConnection("qbit.example", username = "u").validate(MonitorService.QBITTORRENT) }
        ServiceConnection("qbit.example", username = "u", password = "p").validate(MonitorService.QBITTORRENT)
        ServiceConnection("deluge.example", password = "p").validate(MonitorService.DELUGE)
        assertFailsWith<IllegalArgumentException> { ServiceConnection("deluge.example", username = "u", password = "p").validate(MonitorService.DELUGE) }
    }

    @Test fun `exchange opts in to basic authentication and form posts`() = runTest {
        val server = MockServer(this) { respondJson("{}") }
        val connection = ServiceConnection("service.example", username = "user", password = "pass")
        val transport = ServiceHttp(server.http, connection, UnconfinedTestDispatcher(testScheduler))
        transport.exchange("no-auth", basicAuth = false)
        transport.exchange("auth", form = mapOf("a b" to "c&d"), basicAuth = true)
        assertNull(server.requests[0].headers[HttpHeaders.Authorization])
        assertEquals("Basic dXNlcjpwYXNz", server.requests[1].headers[HttpHeaders.Authorization])
        assertEquals("a+b=c%26d", (server.requests[1].body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
        transport.close(); server.http.close()
    }

    @Test fun `cookies reject malformed values`() = runTest {
        val server = MockServer(this) { respondJson("{}") }
        val transport = ServiceHttp(server.http, ServiceConnection("service.example", "key"), UnconfinedTestDispatcher(testScheduler))
        assertEquals("ok", transport.cookie(headersOf(HttpHeaders.SetCookie, "SID=ok; Path=/"), "SID"))
        assertEquals("ok", transport.cookie(headersOf(HttpHeaders.SetCookie, "SID=ok; Path=/; HttpOnly; Partitioned;"), "SID"))
        assertFailsWith<ServiceException> { transport.cookie(headersOf(HttpHeaders.SetCookie, "SID=" + "x".repeat(513)), "SID") }
        assertFailsWith<ServiceException> { transport.cookie(headersOf(HttpHeaders.SetCookie, "SID=bad\u0001"), "SID") }
        transport.close(); server.http.close()
    }

    @Test fun `monitor store reuses and replaces a per service session`() = runTest {
        val connections = ServiceConnections(MemorySecretStore(), "profile")
        connections.put(MonitorService.TRANSMISSION, ServiceConnection("transmission.example"))
        val server = MockServer(this) { request ->
            if (request.headers["X-Transmission-Session-Id"] != "session-one")
                respond("", HttpStatusCode.Conflict, headersOf("X-Transmission-Session-Id", "session-one"))
            else respondJson("""{"result":"success","arguments":{"torrents":[]}}""")
        }
        val store = MonitorStore(connections, server.http, backgroundScope, listOf(MonitorService.TRANSMISSION), dispatcher = UnconfinedTestDispatcher(testScheduler))
        store.refresh().join()
        assertEquals(2, server.requests.size)
        store.refresh().join()
        assertEquals(3, server.requests.size)
        store.connect(MonitorService.TRANSMISSION, "transmission.example")
        runCurrent()
        store.refresh().join()
        assertEquals(5, server.requests.size)
        store.close(); server.http.close()
    }
}
