package com.edde746.plezy.presentation.settings

import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.backup.BackupDestinations
import com.edde746.plezy.settings.backup.BackupScheduler
import com.edde746.plezy.settings.backup.DestinationConfig
import com.edde746.plezy.settings.backup.DestinationKind
import com.edde746.plezy.settings.backup.BackupTestData
import com.edde746.plezy.settings.sync.GitContents
import com.edde746.plezy.settings.sync.RemoteFile
import com.edde746.plezy.settings.sync.SettingsSync
import com.edde746.plezy.settings.sync.SyncDeviceClass
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fork: UI-store regression tests keep credentials out of renderable state and exercise the guided flows. */
class BackupStoreTest {
    @Test
    fun backupNowWritesSnapshotAndRemembersItsDestination(): Unit = runTest {
        val fixture = BackupTestData()
        val http = HttpClient(MockEngine { respond("{}") })
        try {
            val destinations = BackupDestinations(fixture.data.deviceSettings, fixture.secrets, http, "/files")
            destinations.save(DestinationConfig("dav", DestinationKind.WEBDAV, "Cloud", mapOf(
                "url" to "https://dav.example/backups", "username" to "sam",
            )), "tok-FAKE-123")
            val store = store(fixture, http, destinations)
            settle()
            store.startBackup(); store.backUpNow("dav", false, null, null); settle()
            assertEquals("Cloud", fixture.service().lastBackup()?.label)
            assertIs<BackupView.Main>(store.state.value.view)
        } finally { http.close(); fixture.close() }
    }

    @Test
    fun passphraseValidationWritesNothingAndStateNeverContainsIt(): Unit = runTest {
        val fixture = BackupTestData()
        val http = HttpClient(MockEngine { respond("{}") })
        try {
            val store = store(fixture, http)
            settle()
            store.startBackup()
            store.backUpNow("device", true, "tok-FAKE-123", "different")
            settle()
            assertTrue(store.state.value.error.orEmpty().contains("don't match"))
            assertNull(fixture.data.deviceSettings.value(AppSettings.backupLast))
            assertFalse(store.state.value.toString().contains("tok-FAKE-123"))

            store.backUpNow("device", true, "short", "short")
            settle()
            assertTrue(store.state.value.error.orEmpty().contains("8 characters"))
            assertNull(fixture.data.deviceSettings.value(AppSettings.backupLast))
        } finally { http.close(); fixture.close() }
    }

    @Test
    fun restoreListsPreviewsAndAppliesAndWrongPassphraseIsPlainLanguage(): Unit = runTest {
        val fixture = BackupTestData()
        val bytes = fixture.service().snapshot("tok-FAKE-123")
        val http = HttpClient(MockEngine { respond(bytes.decodeToString()) })
        try {
            val destinations = BackupDestinations(fixture.data.deviceSettings, fixture.secrets, http, "/files")
            destinations.save(DestinationConfig("other", DestinationKind.LAN, "Other TV", mapOf("host" to "other.local")), "tok-FAKE-123")
            val store = store(fixture, http, destinations)
            settle()
            store.startRestore(); store.pickRestoreSource("other"); settle()
            val snapshots = assertIs<BackupView.Snapshots>(store.state.value.view)
            store.pickSnapshot(snapshots.snapshots.single().id); settle()
            assertIs<BackupView.RestorePreview>(store.state.value.view)
            store.unlockSecrets("not-the-passphrase"); settle()
            assertEquals("That passphrase doesn't open this backup.", store.state.value.error)
            assertFalse(store.state.value.toString().contains("not-the-passphrase"))
            store.applyRestore(false, null); settle()
            assertIs<BackupView.Done>(store.state.value.view)
        } finally { http.close(); fixture.close() }
    }

    @Test
    fun failedSetupKeepsSafeFieldsAndScheduleIsPersisted(): Unit = runTest {
        val fixture = BackupTestData()
        val http = HttpClient(MockEngine { respond("no", HttpStatusCode.Unauthorized) })
        try {
            val store = store(fixture, http)
            settle()
            store.addDestination(DestinationKind.WEBDAV)
            val fields = mapOf("label" to "Cloud", "url" to "https://dav.example/backups", "username" to "sam")
            store.saveSetup(fields, "tok-FAKE-123"); settle()
            val setup = assertIs<BackupView.Setup>(store.state.value.view)
            assertEquals(fields, setup.values)
            assertTrue(setup.error.orEmpty().contains("Saved, but CouchGoblin couldn't reach it"))
            assertFalse(store.state.value.toString().contains("tok-FAKE-123"))

            store.setSchedule("change"); settle()
            assertEquals("change", fixture.data.deviceSettings.value(AppSettings.backupSchedule))
        } finally { http.close(); fixture.close() }
    }

    private fun kotlinx.coroutines.test.TestScope.store(
        fixture: BackupTestData,
        http: HttpClient,
        destinations: BackupDestinations = BackupDestinations(fixture.data.deviceSettings, fixture.secrets, http, "/files"),
    ): BackupStore {
        val sync = SettingsSync(fixture.data.settingsBackup, fixture.data.deviceSettings, fixture.secrets, fixture.gates, { _, _ -> EmptyGit }, fixture.clock, SyncDeviceClass.TV)
        val scheduler = BackupScheduler(fixture.data.deviceSettings, fixture.data.settingsBackup, {}, fixture.clock, backgroundScope)
        val gitStore = SettingsSyncStore(sync, {}, this)
        return BackupStore(destinations, fixture.service(), scheduler, fixture.data.deviceSettings, sync, gitStore, {}, this)
    }

    private object EmptyGit : GitContents {
        override suspend fun get(path: String): RemoteFile? = null
        override suspend fun put(path: String, bytes: ByteArray, sha: String?, message: String): String = "fake"
        override suspend fun checkAccess() = Unit
    }

    /** The database and the mock engine answer on their own threads: let that work land before checking state. */
    private suspend fun kotlinx.coroutines.test.TestScope.settle() = repeat(30) {
        runCurrent()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(10) }
    }
}
