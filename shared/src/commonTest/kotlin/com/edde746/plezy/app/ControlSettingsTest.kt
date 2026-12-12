package com.edde746.plezy.app

import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.SettingsSections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Fork: every portable setting is deliberately assigned to a settings page; GENERAL is the explicit fallback. */
class ControlSettingsTest {
    @Test
    fun everyPortableSettingHasAnExplicitSettingsPageOrGeneralFallback() {
        AppSettings.all.filter { setting ->
            setting.policy.export && !setting.key.startsWith("library_lock") && !setting.key.startsWith("settings_sync") &&
                setting.key !in setOf(AppSettings.remoteControl.key, AppSettings.remoteControlName.key)
        }.forEach { setting ->
            assertNotNull(SettingsSections.page(setting.key))
        }
    }

    @Test
    fun `control port has the documented bounded range`() {
        val bounds = AppSettings.numericBounds(AppSettings.remoteControlPort)
        assertEquals(1024.0, bounds?.start)
        assertEquals(65535.0, bounds?.endInclusive)
    }

    @Test
    fun `settings response includes labels for web clients`(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val setting = responseJson(AppControl(app).call("GET", "/settings").body)["settings"]!!.jsonArray.first().jsonObject
            assertTrue(setting["title"]!!.jsonPrimitive.content.isNotBlank())
            assertTrue(setting["section"]!!.jsonPrimitive.content.isNotBlank())
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun `resolved theme endpoint exposes only web colour tokens`(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val body = responseJson(AppControl(app).call("GET", "/theme").body)
            listOf("background", "surface", "surfaceVariant", "primary", "onPrimary", "text", "muted", "outline", "error", "success").forEach {
                assertTrue(body[it]!!.jsonPrimitive.content.matches(Regex("#[0-9A-F]{6}")))
            }
            assertTrue("dark" in body)
            assertFalse(body.keys.any { it.contains("secret", ignoreCase = true) || it.contains("token", ignoreCase = true) })
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun `every remotely controllable portable setting appears in settings response`(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val keys = responseJson(AppControl(app).call("GET", "/settings").body)["settings"]!!.jsonArray
                .map { it.jsonObject["key"]!!.jsonPrimitive.content }.toSet()
            AppSettings.all.filter { setting ->
                setting.policy.export && !setting.key.startsWith("library_lock") && !setting.key.startsWith("settings_sync") &&
                    setting.key !in setOf(AppSettings.remoteControl.key, AppSettings.remoteControlName.key)
            }.forEach { assertTrue(it.key in keys, "${it.key} must be in GET /settings or explicitly documented") }
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun bulkSettingsAreAtomicAndUnknownKeysAreReported(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent(); val control = AppControl(app)
            val before = app.graph.data.deviceSettings.value(AppSettings.enableHdr)
            val invalid = control.call("POST", "/settings", """{"values":{"enable_hdr":false,"enable_hardware_decoding":"bad"}}""")
            assertEquals(400, invalid.status)
            assertEquals(before, app.graph.data.deviceSettings.value(AppSettings.enableHdr))
            val valid = control.call("POST", "/settings", """{"values":{"enable_hdr":false,"enable_hardware_decoding":false}}""")
            assertEquals(200, valid.status)
            assertTrue(valid.body.contains("enable_hdr")); assertFalse(app.graph.data.deviceSettings.value(AppSettings.enableHdr))
            assertEquals(404, control.call("POST", "/settings", """{"key":"library_lock_gates","value":[]}""").status)
            val get = responseJson(control.call("POST", "/settings/get", """{"keys":["enable_hdr","missing"]}""").body)
            assertEquals(listOf("missing"), get["unknown"]!!.jsonArray.map { it.jsonPrimitive.content })
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun settingsWriteRejectsValuesThatDoNotMatchTheirDeclaredTypes(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent(); val control = AppControl(app)
            val original = app.graph.data.deviceSettings.value(AppSettings.enableHdr)
            assertEquals(400, control.call("POST", "/settings", """{"key":"enable_hdr","value":"not a boolean"}""").status)
            assertEquals(original, app.graph.data.deviceSettings.value(AppSettings.enableHdr))
            assertEquals(400, control.call("POST", "/settings", """{"key":"library_quick_filters","value":"not a list"}""").status)
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun sectionGatesAndImportExportRespectTheLock(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (app, control) = lockedControl(gates = listOf("SETTINGS=off", "SETTINGS_APPEARANCE=on"))
        try {
            runCurrent()
            assertEquals(403, control.call("POST", "/settings", """{"key":"theme_mode","value":"SYSTEM"}""").status)
            // A body mixing an unknown `key` with `values` must not slip a gated section past the lock.
            val themeBefore = app.graph.data.deviceSettings.value(AppSettings.themeMode)
            val mixed = control.call("POST", "/settings", """{"key":"nonexistent","values":{"theme_mode":"${if (themeBefore == com.edde746.plezy.settings.ThemeMode.DARK) "light" else "dark"}"}}""")
            assertNotEquals(200, mixed.status)
            assertEquals(themeBefore, app.graph.data.deviceSettings.value(AppSettings.themeMode))
            assertEquals(200, control.call("POST", "/settings", """{"key":"enable_hdr","value":false}""").status)
            assertEquals(200, control.call("POST", "/lock/unlock", """{"pin":"2468"}""").status)
            control.call("POST", "/settings", """{"key":"enable_hdr","value":false}""")
            val exported = responseJson(control.call("GET", "/settings/export").body)
            control.call("POST", "/settings", """{"key":"enable_hdr","value":true}""")
            assertEquals(200, control.call("POST", "/settings/import", buildJsonObject { put("document", exported) }.toString()).status)
            assertFalse(app.graph.data.deviceSettings.value(AppSettings.enableHdr))

            val document = """{"syncFormat":1,"updatedAt":"2026-01-01T00:00:00Z","updatedBy":"test","prefs":{"library_lock_owner":{"type":"string","value":"other","modifiedAt":"2026-01-01T00:00:00Z"},"library_lock_gates":{"type":"stringList","value":["SETTINGS=off","LIBRARIES=off"],"modifiedAt":"2026-01-01T00:00:00Z"}}}"""
            val imported = control.call("POST", "/settings/import", "{\"document\":$document}")
            assertEquals(200, imported.status)
            assertTrue(imported.body.contains("library_lock_owner"))
            assertFalse(app.graph.data.deviceSettings.value(AppSettings.libraryLockGates).contains("LIBRARIES=off"))

            control.call("POST", "/lock/lock")
            val rows = app.graph.data.deviceSettings.value(AppSettings.libraryLockGates)
            assertEquals(200, control.call("POST", "/settings/import", "{\"document\":$document}").status)
            assertEquals(rows, app.graph.data.deviceSettings.value(AppSettings.libraryLockGates))
        } finally { app.close(); Dispatchers.resetMain() }
    }
}
