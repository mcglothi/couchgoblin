package com.edde746.plezy.monitoring

import com.edde746.plezy.backend.net.MockServer
import com.edde746.plezy.backend.net.respondJson
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class DelugeBackendTest {
    private fun rpc(request: io.ktor.client.request.HttpRequestData) = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
    @Test fun `Deluge logs in connects daemon reuses cookie and maps queue`(): Unit = runTest {
        val server = MockServer(this) { request ->
            val body = rpc(request); val method = body["method"]!!.jsonPrimitive.content; val id = body["id"]!!
            when (method) {
                "auth.login" -> respond("{\"result\":true,\"error\":null,\"id\":$id}", headers = headersOf(HttpHeaders.SetCookie, "_session_id=s; Path=/"))
                "web.connected" -> respondJson("{\"result\":true,\"error\":null,\"id\":$id}")
                "web.update_ui" -> { assertEquals("_session_id=s", request.headers[HttpHeaders.Cookie]); respondJson("""{"result":{"connected":true,"torrents":{"ab12":{"name":"x","progress":25,"download_payload_rate":4,"eta":5,"total_wanted":10,"total_done":3,"state":"Downloading"},"cd34":{"name":"y","progress":100,"download_payload_rate":0,"eta":0,"total_wanted":4,"total_done":4,"state":"Paused"},"not-a-hash":{}} ,"stats":{"download_rate":9}},"error":null,"id":$id}""") }
                "core.pause_torrents", "core.resume_torrents", "core.remove_torrent" -> respondJson("{\"result\":true,\"error\":null,\"id\":$id}")
                else -> error("unexpected $method")
            }
        }
        val client = DownloadClient(server.http, ServiceConnection("d.example", password = "p"), MonitorService.DELUGE, UnconfinedTestDispatcher(testScheduler))
        val queue = client.queue(); client.queue(); client.setPaused("ab12", true); client.setPaused("ab12", false); client.remove("ab12", true)
        assertEquals(2, queue.items.size); assertEquals(.25f, queue.items[0].progress); assertEquals("0:00:05", queue.items[0].eta); assertEquals(7L, queue.items[0].bytesLeft); assertEquals(9L, queue.bytesPerSecond); assertTrue(queue.items[1].paused)
        assertEquals(1, server.requests.count { rpc(it)["method"]!!.jsonPrimitive.content == "auth.login" })
        assertEquals(JsonArray(listOf(JsonPrimitive("ab12"))), rpc(server.requests.first { rpc(it)["method"]!!.jsonPrimitive.content == "core.pause_torrents" })["params"]!!.jsonArray[0])
        client.close(); server.http.close()
    }

    @Test fun `Deluge connects the first online daemon when the web UI is detached`(): Unit = runTest {
        var connected = false
        val server = MockServer(this) { request ->
            val body = rpc(request); val method = body["method"]!!.jsonPrimitive.content; val id = body["id"]!!
            when (method) {
                "auth.login" -> respond("{\"result\":true,\"error\":null,\"id\":$id}", headers = headersOf(HttpHeaders.SetCookie, "_session_id=s; Path=/"))
                "web.connected" -> respondJson("{\"result\":$connected,\"error\":null,\"id\":$id}")
                "web.get_hosts" -> respondJson("{\"result\":[[\"off1\",\"127.0.0.1\",58846,\"\"],[\"on2\",\"127.0.0.1\",58847,\"\"]],\"error\":null,\"id\":$id}")
                "web.get_host_status" -> { val host = body["params"]!!.jsonArray[0].jsonPrimitive.content; respondJson("{\"result\":[\"$host\",\"${if (host == "on2") "Online" else "Offline"}\",\"2.1.1\"],\"error\":null,\"id\":$id}") }
                "web.connect" -> { assertEquals("on2", body["params"]!!.jsonArray[0].jsonPrimitive.content); connected = true; respondJson("{\"result\":[\"core.get_torrents_status\",\"core.pause_torrents\"],\"error\":null,\"id\":$id}") }
                "web.update_ui" -> respondJson("{\"result\":{\"connected\":$connected,\"torrents\":${if (connected) "{}" else "null"},\"stats\":{\"download_rate\":0}},\"error\":null,\"id\":$id}")
                else -> error("unexpected $method")
            }
        }
        val client = DownloadClient(server.http, ServiceConnection("d.example", password = "p"), MonitorService.DELUGE, UnconfinedTestDispatcher(testScheduler))
        assertEquals(0, client.queue().items.size)
        assertTrue(connected)
        client.close(); server.http.close()
    }

    @Test fun `Deluge rejected password latches without further requests`(): Unit = runTest {
        val server = MockServer(this) { request -> respondJson("{\"result\":false,\"error\":null,\"id\":${rpc(request)["id"]}}") }
        val session = ServiceSession()
        val client = DownloadClient(server.http, ServiceConnection("d.example", password = "wrong"), MonitorService.DELUGE, UnconfinedTestDispatcher(testScheduler), session)
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure)
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure)
        assertEquals(1, server.requests.size)
        client.close(); server.http.close()
    }
}
