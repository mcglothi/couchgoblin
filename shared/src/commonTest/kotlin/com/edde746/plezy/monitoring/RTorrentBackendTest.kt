package com.edde746.plezy.monitoring

import com.edde746.plezy.backend.net.MockServer
import com.edde746.plezy.backend.net.respondJson
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class RTorrentBackendTest {
    private val hash = "a".repeat(40)
    private fun form(request: HttpRequestData) = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
    private fun row(open: Int = 1, checking: Int = 0, state: Int = 1, done: Int = 5, chunks: Int = 10, rate: Int = 100, left: Int = 500, hashing: Int = 0, active: Int = 1, message: String = ""): String {
        val values = MutableList(30) { "0" }; values[0] = "$open"; values[1] = "$checking"; values[3] = "$state"; values[4] = "Torrent"; values[6] = "$done"; values[7] = "$chunks"; values[12] = "$rate"; values[19] = "$left"; values[23] = "$hashing"; values[28] = "$active"; values[29] = message
        return values.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
    }

    @Test fun `list uses form basic auth and maps states`() = runTest {
        val other = "b".repeat(40)
        val server = MockServer(this) { request ->
            assertEquals("/rutorrent/plugins/httprpc/action.php", request.url.encodedPath); assertEquals("mode=list", form(request)); assertEquals("Basic dTpw", request.headers[HttpHeaders.Authorization])
            respondJson("""{"t":{"$hash":${row()},"$other":${row(open = 0, rate = 0, left = 0)},"bad":[]}}""")
        }
        val client = DownloadClient(server.http, ServiceConnection("rt.example/rutorrent", username = "u", password = "p"), MonitorService.RTORRENT, UnconfinedTestDispatcher(testScheduler))
        val queue = client.queue()
        assertEquals(100L, queue.bytesPerSecond); assertEquals(2, queue.items.size)
        assertEquals(.5f, queue.items[0].progress); assertEquals("0:00:05", queue.items[0].eta); assertEquals(500L, queue.items[0].bytesLeft); assertEquals(DownloadState.DOWNLOADING, queue.items[0].state)
        assertTrue(queue.items[1].paused); assertNull(queue.items[1].eta); assertEquals("Stopped", queue.items[1].status); assertEquals(DownloadState.PAUSED, queue.items[1].state)
        client.close(); server.http.close()
    }

    @Test fun `list accepts empty arrays and actions use documented modes`() = runTest {
        val server = MockServer(this) { request -> if (form(request) == "mode=list") respondJson("""{"t":[]}""") else respondJson("[]") }
        val client = DownloadClient(server.http, ServiceConnection("rt.example", username = "u", password = "p"), MonitorService.RTORRENT, UnconfinedTestDispatcher(testScheduler))
        assertTrue(client.queue().items.isEmpty()); client.setPaused(hash, true); client.setPaused(hash, false); client.remove(hash, false); client.remove(hash, true)
        assertEquals(listOf("mode=list", "mode=pause&hash=${hash.uppercase()}", "mode=start&hash=${hash.uppercase()}", "mode=remove&hash=${hash.uppercase()}", "mode=removewithdata&hash=${hash.uppercase()}"), server.requests.map(::form))
        assertFailsWith<ServiceException> { client.remove("not-a-hash", false) }
        client.close(); server.http.close()
    }

    @Test fun `HTTP auth rejection latches and sends no later request`() = runTest {
        val server = MockServer(this) { respond("", HttpStatusCode.Unauthorized) }
        val client = DownloadClient(server.http, ServiceConnection("rt.example", username = "u", password = "p"), MonitorService.RTORRENT, UnconfinedTestDispatcher(testScheduler))
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure)
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure); assertEquals(1, server.requests.size)
        client.close(); server.http.close()
    }
}
