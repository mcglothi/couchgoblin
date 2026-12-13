package com.edde746.plezy.settings.backup

import com.edde746.plezy.data.db.Device_setting
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.export.SettingsBackup
import com.edde746.plezy.settings.sync.SyncDeviceClass
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class BackupServiceTest {
    @Test fun restoringAnOldSnapshotUsesTheSharedSidebarMigration() = runTest {
        val target = BackupTestData()
        try {
            fun entry(type: String, value: kotlinx.serialization.json.JsonElement) = buildJsonObject { put("type", type); put("value", value) }
            val pins = buildJsonArray { add(JsonPrimitive("server:shows")); add(JsonPrimitive("server:movies")) }
            val snapshot = BackupSnapshot(
                JsonObject(mapOf(
                    "sidebar_library_pins" to entry("stringList", pins),
                    "show_explore_tab" to entry("bool", JsonPrimitive(false)),
                )), "old", Instant.DISTANT_PAST, "old", "Old TV", SyncDeviceClass.TV.id,
            ).encode()

            target.service().applyRestore(target.service().prepareRestore(snapshot))

            val layout = target.data.deviceSettings.value(AppSettings.sidebarLayout)
            assertEquals(listOf("library:server:shows", "library:server:movies"), layout.filter { it.id.startsWith("library:") && it.visible }.map { it.id })
            assertFalse(layout.single { it.id == "dest:explore" }.visible)
        } finally { target.close() }
    }

    @Test fun snapshotsFilterPrivateRowsAndEncryptedSecretsNeverAppearInBytes() = runTest {
        val fixture = BackupTestData()
        try {
            fixture.data.deviceSettings.set(AppSettings.enableHdr, false)
            fixture.data.db.write {
                listOf("settings_sync_ledger", "settings_sync_stamps", "backup_last", "library_locks").forEach { key ->
                    q.deviceSettingQueries.upsert(Device_setting(key, JsonPrimitive("tok-FAKE-private").toString()))
                }
            }
            fixture.secrets.put("app_lock.pin_hash", "pin-FAKE-hash".encodeToByteArray())
            val plain = fixture.service().snapshot()
            val encrypted = fixture.service().snapshot("passphrase-FAKE")
            listOf("tok-FAKE-private", "pin-FAKE-hash", "settings_sync", "backup_last").forEach { value ->
                assertFalse(plain.decodeToString().contains(value)); assertFalse(encrypted.decodeToString().contains(value))
            }
            val prefs = Json.parseToJsonElement(plain.decodeToString()).jsonObject["prefs"]!!.jsonObject
            assertTrue(AppSettings.enableHdr.key in prefs)
            assertTrue(prefs.keys.none { it.startsWith("settings_sync") || it.startsWith("backup_") || it == "library_locks" })
        } finally { fixture.close() }
    }

    @Test fun restoreKeepsAbsentKeysAndDoesNotTouchSyncRows() = runTest {
        val source = BackupTestData(); val target = BackupTestData()
        try {
            source.data.deviceSettings.set(AppSettings.enableHdr, false)
            val bytes = source.service().snapshot()
            target.data.deviceSettings.set(AppSettings.enableHardwareDecoding, false)
            target.data.db.write {
                q.deviceSettingQueries.upsert(Device_setting("settings_sync_ledger", JsonPrimitive("keep-ledger").toString()))
                q.deviceSettingQueries.upsert(Device_setting("settings_sync_stamps", JsonPrimitive("keep-stamps").toString()))
            }
            val plan = target.service().prepareRestore(bytes)
            assertTrue(plan.merge.applies.any { it.key == AppSettings.enableHdr.key })
            target.service().applyRestore(plan)
            assertFalse(target.data.deviceSettings.value(AppSettings.enableHdr))
            assertFalse(target.data.deviceSettings.value(AppSettings.enableHardwareDecoding))
            assertEquals("\"keep-ledger\"", target.data.db.read { deviceSettingQueries.selectByKey("settings_sync_ledger").executeAsOneOrNull() })
            assertEquals("\"keep-stamps\"", target.data.db.read { deviceSettingQueries.selectByKey("settings_sync_stamps").executeAsOneOrNull() })
        } finally { source.close(); target.close() }
    }

    @Test fun wrongPassphraseDoesNotApplySettingsAndOldExportRestores() = runTest {
        val source = BackupTestData(); val target = BackupTestData()
        try {
            source.data.deviceSettings.set(AppSettings.enableHdr, false)
            val encrypted = source.service().snapshot("passphrase-FAKE")
            val plan = target.service().prepareRestore(encrypted)
            assertFailsWith<BackupError.WrongPassphrase> { target.service().applyRestore(plan, "wrong-passphrase") }
            assertTrue(target.data.deviceSettings.value(AppSettings.enableHdr))
            val old = source.data.settingsBackup.export("scope", "test", "test", source.clock.now())
            target.service().applyRestore(target.service().prepareRestore(old))
            assertFalse(target.data.deviceSettings.value(AppSettings.enableHdr))
        } finally { source.close(); target.close() }
    }

    @Test fun crossClassSkipsClassKeysAndBackupPrunesOnlyThisDevice() = runTest {
        val fixture = BackupTestData()
        try {
            fixture.data.deviceSettings.set(AppSettings.libraryDensity, 4)
            val tvBytes = fixture.service().snapshot()
            val phone = BackupService(fixture.data.settingsBackup, fixture.data.deviceSettings, fixture.gates, fixture.bundle(),
                SyncDeviceClass.PHONE, { "Phone" }, "test", "test", fixture.clock, iterations = 1_000, allowWeakIterations = true)
            val plan = phone.prepareRestore(tvBytes)
            assertEquals(1, plan.skippedDeviceClassKeys)

            val destination = MemoryDestination()
            repeat(3) {
                fixture.time.now += 1_000
                fixture.service(keep = 2).backUp(destination, "memory", "Memory")
            }
            destination.rows += SnapshotInfo("couchgoblin-phone-other-20261211T120000Z.json", Instant.parse("2026-12-11T12:00:00Z"), "other", "phone")
            assertEquals(2, destination.rows.count { it.deviceClass == "tv" })
            assertEquals(1, destination.rows.count { it.deviceClass == "phone" })
            assertNotNull(fixture.service().lastBackup())
        } finally { fixture.close() }
    }

    private class MemoryDestination : BackupDestination {
        override val kind = DestinationKind.DEVICE
        val rows = mutableListOf<SnapshotInfo>()
        private val bytes = mutableMapOf<String, ByteArray>()
        override suspend fun check() = Unit
        override suspend fun list(): List<SnapshotInfo> = rows.sortedByDescending { it.createdAt }
        override suspend fun read(id: String): ByteArray = bytes[id] ?: throw BackupError.NotFound()
        override suspend fun write(info: SnapshotInfo, bytes: ByteArray): SnapshotInfo {
            rows.removeAll { it.id == info.id }
            val saved = info.copy(sizeBytes = bytes.size.toLong())
            rows += saved; this.bytes[info.id] = bytes
            return saved
        }
        override suspend fun delete(id: String) { rows.removeAll { it.id == id }; bytes.remove(id) }
    }

    @Test fun signInsTravelOnlyEncryptedAndRestoreWithThePassphrase() = runTest {
        val source = BackupTestData(); val target = BackupTestData()
        try {
            source.connections.upsert(com.edde746.plezy.data.connections.StoredConnection("jelly", com.edde746.plezy.model.BackendKind.JELLYFIN,
                Json.parseToJsonElement("""{"baseUrl":"https://jelly.example.test","baseUrls":["https://jelly.example.test"],"serverName":"Jelly Test","serverMachineId":"machine","userId":"user","userName":"test","accessToken":"tok-FAKE-jelly-secret","deviceId":"device","isAdministrator":false,"primaryImageTag":null}""").jsonObject, 1))
            source.profiles.upsert(com.edde746.plezy.profiles.LocalProfile("local", "Local", pinHash = "pin-FAKE-profile", createdAt = 1))
            source.arr("local").put(com.edde746.plezy.arr.ArrService.SONARR, com.edde746.plezy.arr.ArrConnection("https://arr.example.test", "key-FAKE-sonarr-secret"))
            val secrets = listOf("tok-FAKE-jelly-secret", "key-FAKE-sonarr-secret", "pin-FAKE-profile")

            val plain = source.service().snapshot().decodeToString()
            val encrypted = source.service().snapshot("passphrase-FAKE")
            secrets.forEach { value ->
                assertFalse(plain.contains(value), "settings-only snapshot leaked $value")
                assertFalse(encrypted.decodeToString().contains(value), "encrypted snapshot leaked $value in plaintext")
            }
            assertFalse(plain.contains("\"secrets\""))

            val plan = target.service().prepareRestore(encrypted)
            assertTrue(plan.hasSecrets)
            assertEquals(listOf("Jelly Test"), target.service().previewSecrets(plan, "passphrase-FAKE").servers)
            target.service().applyRestore(plan, "passphrase-FAKE")
            assertTrue(target.connections.list().single().config.toString().contains("tok-FAKE-jelly-secret"))
            assertEquals("key-FAKE-sonarr-secret", target.arr("local").get(com.edde746.plezy.arr.ArrService.SONARR)?.apiKey)
            assertEquals(null, target.profiles.list().single().pinHash)
        } finally { source.close(); target.close() }
    }
}
