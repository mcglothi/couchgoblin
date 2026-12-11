package com.edde746.plezy.settings.backup

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

/** Fork: opt-in SMBJ round-trip; it does nothing unless all `COUCHGOBLIN_SMB_*` variables are supplied. */
class SmbjClientLiveTest {
    @Test
    fun writesListsReadsAndDeletesASnapshot() = runBlocking {
        val url = System.getenv("COUCHGOBLIN_SMB_URL")?.takeIf { it.startsWith("smb://") } ?: return@runBlocking
        val user = System.getenv("COUCHGOBLIN_SMB_USER")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val password = System.getenv("COUCHGOBLIN_SMB_PASSWORD")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val parts = url.removePrefix("smb://").trim('/').split('/')
        if (parts.size < 2) return@runBlocking
        val destination = SmbDestination(SmbConfig(parts[0], parts[1], parts.drop(2).joinToString("/").ifBlank { "CouchGoblin" }, username = user, password = password))
        val now = Clock.System.now()
        val info = SnapshotInfo(SnapshotNames.name("desktop", "smbj live test", now), now, "smbj-live-test", "desktop")
        val bytes = """{"formatVersion":1,"prefs":{}}""".encodeToByteArray()
        destination.check()
        try {
            destination.write(info, bytes)
            assertTrue(destination.list().any { it.id == info.id })
            assertContentEquals(bytes, destination.read(info.id))
        } finally {
            destination.delete(info.id)
        }
    }
}
