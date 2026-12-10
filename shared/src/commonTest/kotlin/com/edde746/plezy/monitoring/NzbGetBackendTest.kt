package com.edde746.plezy.monitoring

import com.edde746.plezy.backend.net.MockServer
import com.edde746.plezy.backend.net.respondJson
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class NzbGetBackendTest {
    private fun body(request: HttpRequestData) = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
    private val groups = """[{"NZBID":1,"NZBName":"One","Status":"DOWNLOADING","FileSizeLo":1000,"FileSizeHi":0,"RemainingSizeLo":500,"RemainingSizeHi":0},{"NZBID":2,"NZBName":"Paused","Status":"PAUSED","FileSizeMB":2,"RemainingSizeMB":1},{"NZBID":"bad","Status":"QUEUED"}]"""
    private val status = """{"DownloadRate":100,"DownloadPaused":false}"""

    @Test fun `queue uses JSON RPC basic auth and maps groups`() = runTest {
        val server = MockServer(this) { request ->
            assertEquals("/proxy/jsonrpc", request.url.encodedPath); assertEquals(HttpMethod.Post, request.method)
            assertEquals("Basic dTpw", request.headers[HttpHeaders.Authorization])
            when (body(request)["method"]!!.jsonPrimitive.content) {
                "listgroups" -> respondJson("""{"version":"1.1","id":1,"result":$groups}""")
                "status" -> respondJson("""{"version":"1.1","id":2,"result":$status}""")
                else -> error("unexpected request")
            }
        }
        val client = DownloadClient(server.http, ServiceConnection("nzb.example/proxy", username = "u", password = "p"), MonitorService.NZBGET, UnconfinedTestDispatcher(testScheduler))
        val queue = client.queue()
        assertEquals(100L, queue.bytesPerSecond); assertFalse(queue.paused!!); assertEquals(2, queue.items.size)
        assertEquals(.5f, queue.items[0].progress); assertEquals(100L, queue.items[0].bytesPerSecond); assertEquals("0:00:05", queue.items[0].eta); assertEquals(500L, queue.items[0].bytesLeft); assertEquals(DownloadState.DOWNLOADING, queue.items[0].state)
        assertTrue(queue.items[1].paused); assertEquals(0L, queue.items[1].bytesPerSecond); assertNull(queue.items[1].eta); assertEquals(1L * 1024 * 1024, queue.items[1].bytesLeft); assertEquals(.5f, queue.items[1].progress); assertEquals(DownloadState.PAUSED, queue.items[1].state)
        assertEquals(listOf("listgroups", "status"), server.requests.map { body(it)["method"]!!.jsonPrimitive.content })
        client.close(); server.http.close()
    }

    @Test fun `queue repeats stateless RPC calls without a login request`() = runTest {
        val server = MockServer(this) { request -> respondJson("""{"id":${body(request)["id"]},"result":${if (body(request)["method"]!!.jsonPrimitive.content == "status") status else "[]"}}""") }
        val client = DownloadClient(server.http, ServiceConnection("nzb.example", username = "u", password = "p"), MonitorService.NZBGET, UnconfinedTestDispatcher(testScheduler))
        client.queue(); client.queue()
        assertEquals(listOf("listgroups", "status", "listgroups", "status"), server.requests.map { body(it)["method"]!!.jsonPrimitive.content })
        client.close(); server.http.close()
    }

    @Test fun `faults actions and rejected basic auth map safely`() = runTest {
        var reject = false
        val server = MockServer(this) { request ->
            if (reject) respond("", HttpStatusCode.Unauthorized) else when (body(request)["method"]!!.jsonPrimitive.content) {
                "editqueue", "pausedownload", "resumedownload" -> respondJson("""{"result":true}""")
                else -> respondJson("""{"result":[]}""")
            }
        }
        val client = DownloadClient(server.http, ServiceConnection("nzb.example", username = "u", password = "p"), MonitorService.NZBGET, UnconfinedTestDispatcher(testScheduler))
        client.setPaused(null, true); client.setPaused("7", false); client.remove("7", false); client.remove("7", true)
        val commands = server.requests.map { body(it) }
        assertEquals("pausedownload", commands[0]["method"]!!.jsonPrimitive.content)
        val resumeParams = commands[1]["params"]!!.jsonArray
        assertEquals("GroupResume", resumeParams[0].jsonPrimitive.content); assertEquals("", resumeParams[1].jsonPrimitive.content); assertEquals(7L, resumeParams[2].jsonArray[0].jsonPrimitive.long)
        assertEquals("GroupDelete", commands[2]["params"]!!.jsonArray[0].jsonPrimitive.content); assertEquals("GroupFinalDelete", commands[3]["params"]!!.jsonArray[0].jsonPrimitive.content)
        assertFailsWith<ServiceException> { client.remove("-1", false) }
        reject = true
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure)
        val count = server.requests.size
        assertEquals(ServiceFailure.AUTH, assertFailsWith<ServiceException> { client.queue() }.failure); assertEquals(count, server.requests.size)
        client.close(); server.http.close()
    }

    @Test fun `access denied RPC fault is forbidden`() = runTest {
        val server = MockServer(this) { respondJson("""{"error":{"code":401,"message":"private"}}""") }
        val client = DownloadClient(server.http, ServiceConnection("nzb.example", username = "u", password = "p"), MonitorService.NZBGET, UnconfinedTestDispatcher(testScheduler))
        assertEquals(ServiceFailure.FORBIDDEN, assertFailsWith<ServiceException> { client.queue() }.failure)
        client.close(); server.http.close()
    }
}
