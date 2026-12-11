package com.edde746.plezy.settings.backup

import com.edde746.plezy.settings.AppSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupDestinationsTest {
    @Test
    fun savesCoordinatesButNeverSecretThenRemovesBoth(): Unit = runTest {
        val data = BackupTestData()
        val http = HttpClient(MockEngine { respond("{}") })
        try {
            val store = BackupDestinations(data.data.deviceSettings, data.secrets, http, "/files")
            val config = DestinationConfig("dav", DestinationKind.WEBDAV, "NAS", mapOf("url" to "https://dav.example/backups", "username" to "alice"))
            store.save(config, "tok-FAKE-123")
            assertEquals(listOf("device", "dav"), store.list().map { it.id })
            assertEquals(config, store.get("dav"))
            assertTrue(data.data.deviceSettings.value(AppSettings.backupDestinations).toString().contains("tok-FAKE-123").not())
            assertNotNull(data.secrets.get("backup.dest.dav.secret"))
            store.remove("dav")
            assertNull(store.get("dav"))
            assertNull(data.secrets.get("backup.dest.dav.secret"))
            assertEquals("device", store.list().single().id)
        } finally { http.close(); data.close() }
    }

    @Test
    fun validatesPlainLanguageRequiredFields(): Unit = runTest {
        val data = BackupTestData()
        val http = HttpClient(MockEngine { respond("{}") })
        try {
            val store = BackupDestinations(data.data.deviceSettings, data.secrets, http, "/files")
            val error = assertFailsWith<BackupError.Invalid> { store.save(DestinationConfig("lan", DestinationKind.LAN, "LAN", emptyMap())) }
            assertTrue(error.message.orEmpty().contains("Host is required"))
            assertFailsWith<BackupError.Invalid> { store.remove("device") }
        } finally { http.close(); data.close() }
    }
}
