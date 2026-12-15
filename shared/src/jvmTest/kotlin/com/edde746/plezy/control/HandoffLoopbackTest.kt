package com.edde746.plezy.control

import com.edde746.plezy.app.ContinueOnController
import com.edde746.plezy.app.HandoffControl
import com.edde746.plezy.presentation.cast.CastDeviceKind
import com.edde746.plezy.presentation.player.ContinueOnPromptKind
import com.edde746.plezy.secrets.MemorySecretStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.network.selector.SelectorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fork: end-to-end loopback tests of `HandoffClient` + `ContinueOnController` against a real `ControlServer`,
 * covering bearer-token pairing, `webUiLock` PIN/password unlock, server-access refusal, and stopping local playback
 * only after target acceptance.
 */
class HandoffLoopbackTest {
    private fun withControlServer(
        token: String = "abcd-efgh-2345-6789",
        webUiLockMode: String = "none",
        pin: String = "2468",
        handler: suspend (ControlRequest) -> ControlResponse,
        block: suspend (port: Int, http: HttpClient) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val selector = SelectorManager(Dispatchers.IO)
        val sessions = WebUiSessionGate(
            mode = { webUiLockMode },
            verifyPin = { it == pin },
            verifyPassword = { it == "secret-pass" },
            hasTvPin = { webUiLockMode == "app_pin" },
        )
        val server = ControlServer(
            selector = selector,
            scope = scope,
            token = { token },
            handle = handler,
            port = 0,
            webUiSessions = sessions,
            webUiLockActive = { webUiLockMode != "none" },
        )
        val http = HttpClient(OkHttp)
        try {
            val port = server.open()
            block(port, http)
        } finally {
            http.close()
            server.close()
            selector.close()
            scope.cancel()
        }
    }

    private suspend fun awaitUntil(timeoutMs: Long = 3_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) error("Timed out waiting for condition")
            delay(10)
        }
    }

    @Test
    fun `unpaired peer prompts for token and rejects bad token without stopping local before succeeding`() {
        val received = mutableListOf<JsonObject>()
        withControlServer(
            token = "good-pair-tok1",
            handler = { req ->
                assertEquals("POST", req.method)
                assertEquals("/handoff", req.path)
                val body = Json.parseToJsonElement(req.body!!).jsonObject
                received += body
                ControlResponse(200, """{"accepted":true,"title":"Arrival"}""")
            },
        ) { port, http ->
            val secrets = MemorySecretStore()
            val credentials = HandoffCredentialStore(secrets)
            val peer = ControlPeer("peer-tv", "Living Room", "127.0.0.1", port, "Android TV", CastDeviceKind.TV)
            val peers = MutableStateFlow(listOf(peer))
            var stoppedLocal = false
            val notices = mutableListOf<Pair<String, Boolean>>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val controller = ContinueOnController(
                    peers = peers,
                    credentials = credentials,
                    client = HandoffClient(http),
                    currentTarget = { HandoffPayload("srv-1", "42", 95_000L) },
                    stopLocal = { stoppedLocal = true },
                    notify = { text, isError -> notices += text to isError },
                    scope = scope,
                )
                awaitUntil { controller.state.value.devices.size == 1 }

                // First pick has no stored token -> opens TOKEN prompt.
                controller.choose("peer-tv")
                awaitUntil { controller.state.value.prompt?.kind == ContinueOnPromptKind.TOKEN }
                assertFalse(stoppedLocal)

                // Submitting a wrong token gets 401 -> keeps TOKEN prompt open with error, does NOT stop local playback.
                controller.submitCredential("peer-tv", "wrong-token")
                awaitUntil { controller.state.value.prompt?.error != null && !controller.state.value.prompt!!.submitting }
                assertEquals(ContinueOnPromptKind.TOKEN, controller.state.value.prompt?.kind)
                assertFalse(stoppedLocal)
                assertNull(credentials.token("peer-tv"))

                // Submitting the right token sends the handoff, persists token, notifies, and stops local playback.
                controller.submitCredential("peer-tv", "good-pair-tok1")
                awaitUntil { stoppedLocal }
                assertEquals(1, received.size)
                assertEquals("srv-1", received.single()["serverId"]!!.jsonPrimitive.content)
                assertEquals("42", received.single()["ratingKey"]!!.jsonPrimitive.content)
                assertEquals("95000", received.single()["positionMs"]!!.jsonPrimitive.content)
                assertEquals("good-pair-tok1", credentials.token("peer-tv"))
                assertTrue(notices.any { !it.second && it.first.contains("Living Room") })
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `webUiLock target requires unlock session before handoff succeeds`() {
        var handoffsReceived = 0
        withControlServer(
            token = "paired-tok-2",
            webUiLockMode = "app_pin",
            pin = "2468",
            handler = { req ->
                assertEquals("/handoff", req.path)
                handoffsReceived++
                ControlResponse(200, """{"accepted":true,"title":"Dune"}""")
            },
        ) { port, http ->
            val secrets = MemorySecretStore()
            val credentials = HandoffCredentialStore(secrets)
            credentials.saveToken("peer-locked", "paired-tok-2")
            val peer = ControlPeer("peer-locked", "Bedroom TV", "127.0.0.1", port, "Android TV", CastDeviceKind.TV)
            val peers = MutableStateFlow(listOf(peer))
            var stoppedLocal = false
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val controller = ContinueOnController(
                    peers = peers,
                    credentials = credentials,
                    client = HandoffClient(http),
                    currentTarget = { HandoffPayload("srv-1", "99", 12_000L) },
                    stopLocal = { stoppedLocal = true },
                    notify = { _, _ -> },
                    scope = scope,
                )
                awaitUntil { controller.state.value.devices.size == 1 }

                // Target has webUiLock -> 403 Web UI session required -> opens UNLOCK prompt.
                controller.choose("peer-locked")
                awaitUntil { controller.state.value.prompt?.kind == ContinueOnPromptKind.UNLOCK }
                assertFalse(stoppedLocal)
                assertEquals(0, handoffsReceived)

                // Wrong PIN keeps UNLOCK prompt open with error.
                controller.submitCredential("peer-locked", "0000")
                awaitUntil { controller.state.value.prompt?.error != null && !controller.state.value.prompt!!.submitting }
                assertEquals(ContinueOnPromptKind.UNLOCK, controller.state.value.prompt?.kind)
                assertFalse(stoppedLocal)
                assertEquals(0, handoffsReceived)

                // Correct PIN unlocks via /ui/unlock, caches session in memory (not SecretStore), retries /handoff, stops local.
                controller.submitCredential("peer-locked", "2468")
                awaitUntil { stoppedLocal }
                assertEquals(1, handoffsReceived)
                assertNotNull(credentials.session("peer-locked"))
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `target without server access shows error and keeps local playback running`() {
        withControlServer(
            token = "paired-tok-3",
            handler = {
                ControlResponse(
                    403,
                    """{"error":"This device does not have access to that server","code":"${HandoffControl.CODE_NO_SERVER_ACCESS}"}""",
                )
            },
        ) { port, http ->
            val secrets = MemorySecretStore()
            val credentials = HandoffCredentialStore(secrets)
            credentials.saveToken("peer-no-srv", "paired-tok-3")
            val peer = ControlPeer("peer-no-srv", "Guest Shield", "127.0.0.1", port, "Android TV", CastDeviceKind.TV)
            val peers = MutableStateFlow(listOf(peer))
            var stoppedLocal = false
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val controller = ContinueOnController(
                    peers = peers,
                    credentials = credentials,
                    client = HandoffClient(http),
                    currentTarget = { HandoffPayload("private-srv", "7", 5_000L) },
                    stopLocal = { stoppedLocal = true },
                    notify = { _, _ -> },
                    scope = scope,
                )
                awaitUntil { controller.state.value.devices.size == 1 }

                controller.choose("peer-no-srv")
                awaitUntil { controller.state.value.error != null }
                assertFalse(stoppedLocal, "local playback must continue when target has no access to the server")
                assertNull(controller.state.value.prompt)
                assertTrue(controller.state.value.error!!.contains("Guest Shield"))
            } finally {
                scope.cancel()
            }
        }
    }
}
