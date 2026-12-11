package com.edde746.plezy.settings.backup

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SmbDestinationTest {
    @Test
    fun filtersListingsAndRejectsBadNamesBeforeCallingTheClient(): Unit = runTest {
        val fake = FakeSmb(listOf(
            "couchgoblin-tv-lounge-20261211T120000Z.json" to 44L,
            "../evil.json" to 1L,
            "notes.txt" to 1L,
        ))
        val destination = SmbDestination(SmbConfig("host", "share", username = "user", password = "tok-FAKE-123"), fake)
        assertEquals(listOf("couchgoblin-tv-lounge-20261211T120000Z.json"), destination.list().map { it.id })
        assertFailsWith<BackupError.Invalid> { destination.read("../evil.json") }
        assertTrue(fake.reads.isEmpty())
    }

    @Test
    fun unsupportedPlatformIsReportedBeforeNetworkWork(): Unit = runTest {
        val destination = SmbDestination(SmbConfig("host", "share", username = "user", password = "tok-FAKE-123"), null)
        assertFailsWith<BackupError.Unsupported> { destination.check() }
    }

    private class FakeSmb(private val files: List<Pair<String, Long>>) : SmbClient {
        val reads = mutableListOf<String>()
        override suspend fun list() = files
        override suspend fun read(name: String): ByteArray { reads += name; return byteArrayOf() }
        override suspend fun write(name: String, bytes: ByteArray) = Unit
        override suspend fun delete(name: String) = Unit
        override suspend fun check() = Unit
    }
}
