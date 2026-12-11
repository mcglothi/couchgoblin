package com.edde746.plezy.settings.backup

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

class DeviceDestinationTest {
    @Test fun writesListsReadsDeletesAndRejectsPaths() = runTest {
        val directory = Files.createTempDirectory("backup-destination").toString()
        val destination = DeviceDestination(directory)
        val id = "couchgoblin-tv-test-tv-20261211T120000Z.json"
        val info = SnapshotInfo(id, Instant.parse("2026-12-11T12:00:00Z"), "test-tv", "tv")
        destination.write(info, "snapshot".encodeToByteArray())
        Files.writeString(Path.of(directory, "not-a-snapshot.txt"), "ignore")
        assertEquals(listOf(id), destination.list().map { it.id })
        assertContentEquals("snapshot".encodeToByteArray(), destination.read(id))
        destination.delete(id)
        assertTrue(destination.list().isEmpty())
        assertFailsWith<BackupError.Invalid> { destination.read("../x.json") }
        assertFailsWith<BackupError.Invalid> { destination.delete("a/b.json") }
    }
}
