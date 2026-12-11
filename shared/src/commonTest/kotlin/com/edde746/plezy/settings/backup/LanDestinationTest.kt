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

class LanDestinationTest {
    @Test
    fun sendsBearerAndReadsOneRemoteSnapshot(): Unit = runTest {
        val http = HttpClient(MockEngine { request ->
            assertEquals("Bearer tok-FAKE-123", request.headers[HttpHeaders.Authorization])
            assertEquals("/backup", request.url.encodedPath)
            respond("""{"formatVersion":1,"exportedAt":"2026-12-11T12:00:00Z","deviceName":"Living Room","deviceClass":"tv","prefs":{}}""")
        })
        try {
            val destination = LanDestination(http, LanConfig("goblin.local", token = "tok-FAKE-123"))
            val listed = destination.list().single()
            assertEquals("tv", listed.deviceClass)
            assertTrue(listed.id.startsWith("couchgoblin-tv-living-room-"))
            assertEquals(false, destination.writable)
            assertFailsWith<BackupError.NotWritable> { destination.delete(listed.id) }
        } finally { http.close() }
    }

    @Test
    fun mapsAuthAndLockedAnswers(): Unit = runTest {
        for ((status, failure) in listOf(HttpStatusCode.Unauthorized to BackupError.Auth::class, HttpStatusCode.Forbidden to BackupError.Invalid::class)) {
            val http = HttpClient(MockEngine { respond("{}", status) })
            try {
                val destination = LanDestination(http, LanConfig("host", token = "tok-FAKE-123"))
                val thrown = runCatching { destination.check() }.exceptionOrNull()
                assertTrue(failure.isInstance(thrown))
            } finally { http.close() }
        }
    }
}
