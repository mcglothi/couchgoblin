package com.edde746.plezy.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControlBackupTest {
    @Test
    fun backupIsLockedWithSyncAndCarriesSettingsButNoSignIns(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (app, control) = lockedControl()
        val apiKey = "synthetic-sonarr-api-key"
        try {
            runCurrent()
            val locked = control.call("GET", "/backup")
            assertEquals(403, locked.status)
            assertEquals("SETTINGS+SETTINGS_PROFILES_AND_LOCK", responseJson(locked.body)["gate"]!!.jsonPrimitive.content)

            assertEquals(200, control.call("POST", "/lock/unlock", """{"pin":"2468"}""").status)
            val saved = control.call("POST", "/connections", """{"service":"sonarr","url":"http://sonarr.example.test","apiKey":"$apiKey"}""")
            assertEquals(200, saved.status, saved.body)

            val backup = control.call("GET", "/backup")
            assertEquals(200, backup.status, backup.body)
            val snapshot = responseJson(backup.body)
            assertEquals("1", snapshot["couchgoblinBackup"]!!.jsonPrimitive.content)
            assertTrue("prefs" in snapshot, "a backup carries the settings")
            assertFalse("secrets" in snapshot, "the LAN endpoint is settings-only")
            assertFalse(backup.body.contains(apiKey), "no API key in a LAN backup")
            assertFalse(backup.body.contains("2468"), "never the PIN")
        } finally { app.close(); Dispatchers.resetMain() }
    }
}
