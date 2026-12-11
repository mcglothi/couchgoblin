package com.edde746.plezy.app

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpMethod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControlSyncTest {
    @Test
    fun syncUsesForgejoEndToEndAndNeverReturnsItsToken(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val http = HttpClient(MockEngine { request ->
            when {
                request.url.encodedPath == "/api/v1/repos/o/r/branches/main" -> respond("{}", HttpStatusCode.OK)
                request.url.encodedPath.startsWith("/api/v1/repos/o/r/contents/") && request.method == HttpMethod.Get -> respond("{}", HttpStatusCode.NotFound)
                request.url.encodedPath.startsWith("/api/v1/repos/o/r/contents/") -> respond("{\"content\":{\"sha\":\"test\"}}", HttpStatusCode.Created)
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        })
        val token = "synthetic-forgejo-token"
        val (app, control) = lockedControl(http)
        try {
            runCurrent()
            listOf("/sync", "/sync/config", "/sync/token", "/sync/test", "/sync/preview", "/sync/pull", "/sync/push").forEach { path ->
                val method = if (path == "/sync") "GET" else "POST"
                assertEquals(403, control.call(method, path, if (method == "POST") "{}" else null).status, path)
            }
            assertEquals(200, control.call("POST", "/lock/unlock", """{"pin":"2468"}""").status)
            val config = control.call("POST", "/sync/config", """{"provider":"forgejo","baseUrl":"https://forgejo.example.test","owner":"o","repo":"r","token":"$token"}""")
            assertEquals(200, config.status); assertFalse(config.body.contains(token))
            val status = control.call("GET", "/sync")
            assertEquals(200, status.status); assertTrue(status.body.contains("\"hasToken\":true")); assertFalse(status.body.contains(token))
            val tested = control.call("POST", "/sync/test")
            assertEquals(200, tested.status); assertFalse(tested.body.contains(token))
            val preview = control.call("POST", "/sync/preview")
            assertEquals(200, preview.status); assertFalse(preview.body.contains(token))
            val planId = responseJson(preview.body)["planId"]!!.jsonPrimitive.content
            // A malformed key filter is refused, not read as "apply everything".
            assertEquals(400, control.call("POST", "/sync/pull", """{"planId":"$planId","keys":[123]}""").status)
            val pulled = control.call("POST", "/sync/pull", """{"planId":"$planId"}""")
            assertEquals(200, pulled.status); assertFalse(pulled.body.contains(token))
            // A plan is used once.
            assertEquals(410, control.call("POST", "/sync/pull", """{"planId":"$planId"}""").status)
            val expired = control.call("POST", "/sync/pull", """{"planId":"unknown"}""")
            assertTrue(expired.status == 410 || expired.status == 404)
            val pushed = control.call("POST", "/sync/push")
            assertEquals(200, pushed.status); assertFalse(pushed.body.contains(token))
        } finally { app.close(); http.close(); Dispatchers.resetMain() }
    }
}
