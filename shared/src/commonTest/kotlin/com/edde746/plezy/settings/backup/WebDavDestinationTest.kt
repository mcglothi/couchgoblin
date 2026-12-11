package com.edde746.plezy.settings.backup

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WebDavDestinationTest {
    @Test
    fun parsesNamespaceDialectsAndSendsBasicAuthentication(): Unit = runTest {
        val body = """
            <D:multistatus xmlns:D="DAV:" xmlns:lp1="DAV:">
              <D:response><D:href>/backups/couchgoblin-tv-room-20261211T120000Z.json</D:href><D:propstat><D:prop><lp1:getcontentlength>71</lp1:getcontentlength></D:prop></D:propstat></D:response>
              <d:response xmlns:d="DAV:"><d:href>/backups/couchgoblin-desktop-office-20261211T120001Z.json</d:href><d:propstat><d:prop><d:getcontentlength>72</d:getcontentlength></d:prop></d:propstat></d:response>
              <D:response><D:href>/backups/../evil.json</D:href></D:response>
              <D:response><D:href>/backups/notes.txt</D:href></D:response>
            </D:multistatus>
        """.trimIndent()
        val http = HttpClient(MockEngine { request ->
            assertTrue(request.headers[HttpHeaders.Authorization].orEmpty().startsWith("Basic "))
            assertEquals("1", request.headers["Depth"])
            respond(body, HttpStatusCode.MultiStatus)
        })
        try {
            val destination = WebDavDestination(http, WebDavConfig("https://dav.example/backups", "user", "tok-FAKE-123"))
            val snapshots = destination.list()
            assertEquals(listOf("couchgoblin-desktop-office-20261211T120001Z.json", "couchgoblin-tv-room-20261211T120000Z.json"), snapshots.map { it.id })
            assertEquals(71L, snapshots[1].sizeBytes)
        } finally { http.close() }
    }

    @Test
    fun mapsUnauthorizedWithoutExposingPassword(): Unit = runTest {
        val http = HttpClient(MockEngine { respond("no", HttpStatusCode.Unauthorized) })
        try {
            val destination = WebDavDestination(http, WebDavConfig("https://dav.example/backups", "user", "tok-FAKE-123"))
            val failure = assertFailsWith<BackupError.Auth> { destination.list() }
            assertTrue(failure.message.orEmpty().contains("tok-FAKE-123").not())
        } finally { http.close() }
    }
}
