package com.edde746.plezy.arr

import com.edde746.plezy.net.PlezyHttpClient
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Fork: the Arr API key never follows a redirect to another origin on the real engine (OkHttp), not just on MockEngine:
 * PlezyHttpClient's cross-origin hop drops the credential headers ArrClient sends.
 */
class ArrRedirectKeyTest {
    @Test
    fun `api key is not sent to a redirect on another host`() = kotlinx.coroutines.runBlocking {
        var keyAtTarget: String? = "not requested"
        val target = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                keyAtTarget = ex.requestHeaders.getFirst("X-Api-Key")
                val body = """{"records":[],"totalRecords":0}""".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
        // Another origin: same machine, other host name and port.
        val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                ex.responseHeaders.add("Location", "http://localhost:${target.address.port}${ex.requestURI}")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            start()
        }
        val http = PlezyHttpClient.create("test")
        try {
            val queue = ArrClient(http, ArrConnection("http://127.0.0.1:${origin.address.port}", "test-key"), ArrService.SONARR).queue()
            assertEquals(emptyList(), queue)
            assertNull(keyAtTarget)
        } finally {
            http.close()
            origin.stop(0)
            target.stop(0)
        }
    }
}
