package com.edde746.plezy.monitoring

import com.edde746.plezy.backend.net.MockServer
import com.edde746.plezy.backend.net.respondJson
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class QBittorrentBackendTest {
    private fun form(request: io.ktor.client.request.HttpRequestData) = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()

    @Test fun `qBittorrent reuses SID and maps queue plus modern commands`(): Unit = runTest {
        val server = MockServer(this) { request ->
            when (request.url.encodedPath) {
                "/api/v2/auth/login" -> { assertNull(request.headers[HttpHeaders.Authorization]); assertEquals("username=user&password=pass", form(request)); respond("Ok.", headers = headersOf(HttpHeaders.SetCookie, "SID=one; Path=/")) }
                "/api/v2/torrents/info" -> { assertEquals("SID=one", request.headers[HttpHeaders.Cookie]); respondJson("""[{"hash":"ab12","name":"one","progress":0.5,"dlspeed":42,"eta":12,"amount_left":8,"state":"downloading"},{"hash":"cd34","name":"two","progress":2,"dlspeed":0,"eta":8640000,"amount_left":0,"state":"stoppedDL"},{"name":"bad"}]""") }
                "/api/v2/app/webapiVersion" -> respond("2.11.4")
                "/api/v2/torrents/stop", "/api/v2/torrents/start", "/api/v2/torrents/delete" -> respond("")
                else -> error("unexpected path")
            }
        }
        val client = DownloadClient(server.http, ServiceConnection("q.example", username = "user", password = "pass"), MonitorService.QBITTORRENT, UnconfinedTestDispatcher(testScheduler))
        val queue = client.queue(); client.queue(); client.setPaused("ab12", true); client.setPaused(null, false); client.remove("ab12", true)
        assertEquals(2, queue.items.size); assertEquals(.5f, queue.items[0].progress); assertEquals("0:00:12", queue.items[0].eta); assertEquals(8L, queue.items[0].bytesLeft); assertEquals(DownloadState.PAUSED, queue.items[1].state); assertNull(queue.items[1].eta)
        assertEquals(1, server.requests.count { it.url.encodedPath == "/api/v2/auth/login" })
        assertEquals("hashes=ab12", form(server.requests.first { it.url.encodedPath.endsWith("/stop") }))
        assertEquals("hashes=all", form(server.requests.first { it.url.encodedPath.endsWith("/start") }))
        assertEquals("hashes=ab12&deleteFiles=true", form(server.requests.first { it.url.encodedPath.endsWith("/delete") }))
        client.close(); server.http.close()
    }

    @Test fun `qBittorrent relogs once and latches rejected auth`(): Unit = runTest {
        var logins = 0; var reject = false
        val server = MockServer(this) { request ->
            if (request.url.encodedPath == "/api/v2/auth/login") { logins++; respond(if (logins == 3) "Fails." else "Ok.", headers = headersOf(HttpHeaders.SetCookie, "SID=$logins; Path=/")) }
            else if (logins == 1 || reject) respond("", HttpStatusCode.Forbidden) else respondJson("[]")
        }
        val client = DownloadClient(server.http, ServiceConnection("q.example", username = "u", password = "p"), MonitorService.QBITTORRENT, UnconfinedTestDispatcher(testScheduler))
        client.queue(); assertEquals(2, logins); reject = true
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure)
        val requests = server.requests.size; assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure); assertEquals(requests, server.requests.size)
        client.close(); server.http.close()
    }

    @Test fun `qBittorrent 4 uses pause and resume while master login uses 204 and a port cookie`(): Unit = runTest {
        for ((version, login) in listOf("2.9.3" to "legacy", "2.17.0" to "master")) {
            val server = MockServer(this) { request ->
                when (request.url.encodedPath) {
                    "/api/v2/auth/login" -> if (login == "master") respond("", HttpStatusCode.NoContent, headersOf(HttpHeaders.SetCookie, "QBT_SID_8080=two; HttpOnly"))
                        else respond("Ok.", headers = headersOf(HttpHeaders.SetCookie, "SID=one; Path=/"))
                    "/api/v2/app/webapiVersion" -> respond(version)
                    else -> { assertEquals(if (login == "master") "QBT_SID_8080=two" else "SID=one", request.headers[HttpHeaders.Cookie]); respond("") }
                }
            }
            val client = DownloadClient(server.http, ServiceConnection("q.example", username = "user", password = "pass"), MonitorService.QBITTORRENT, UnconfinedTestDispatcher(testScheduler))
            client.setPaused("ab12", true); client.setPaused("ab12", false)
            val paths = server.requests.map { it.url.encodedPath }.filter { "/torrents/" in it }
            assertEquals(if (login == "master") listOf("/api/v2/torrents/stop", "/api/v2/torrents/start") else listOf("/api/v2/torrents/pause", "/api/v2/torrents/resume"), paths)
            client.close(); server.http.close()
        }
    }

    @Test fun `qBittorrent latches when a fresh session is still refused`(): Unit = runTest {
        val server = MockServer(this) { request ->
            if (request.url.encodedPath == "/api/v2/auth/login") respond("Ok.", headers = headersOf(HttpHeaders.SetCookie, "SID=one; Path=/"))
            else respond("Forbidden", HttpStatusCode.Forbidden)
        }
        val client = DownloadClient(server.http, ServiceConnection("q.example", username = "user", password = "pass"), MonitorService.QBITTORRENT, UnconfinedTestDispatcher(testScheduler))
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure)
        val sent = server.requests.size
        assertEquals(4, sent)
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure)
        assertEquals(sent, server.requests.size)
        client.close(); server.http.close()
    }
}
