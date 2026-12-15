package com.edde746.plezy.app

import com.edde746.plezy.testmain.MainSwitch
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.SettingsSections
import com.edde746.plezy.presentation.navigation.SidebarLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val setting = responseJson(AppControl(app).call("GET", "/settings").body)["settings"]!!.jsonArray.first().jsonObject
            assertTrue(setting["title"]!!.jsonPrimitive.content.isNotBlank())
            assertTrue(setting["section"]!!.jsonPrimitive.content.isNotBlank())
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun `resolved theme endpoint exposes only web colour tokens`(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val body = responseJson(AppControl(app).call("GET", "/theme").body)
            listOf("background", "surface", "surfaceVariant", "primary", "onPrimary", "text", "muted", "outline", "error", "success").forEach {
                assertTrue(body[it]!!.jsonPrimitive.content.matches(Regex("#[0-9A-F]{6}")))
            }
            assertTrue("dark" in body)
            assertFalse(body.keys.any { it.contains("secret", ignoreCase = true) || it.contains("token", ignoreCase = true) })
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun `every remotely controllable portable setting appears in settings response`(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val keys = responseJson(AppControl(app).call("GET", "/settings").body)["settings"]!!.jsonArray
                .map { it.jsonObject["key"]!!.jsonPrimitive.content }.toSet()
            AppSettings.all.filter { setting ->
                setting.policy.export && !setting.key.startsWith("library_lock") && !setting.key.startsWith("settings_sync") &&
                    setting.key !in SettingsControl.HIDDEN_KEYS
            }.forEach { assertTrue(it.key in keys, "${it.key} must be in GET /settings or explicitly documented") }
            SettingsControl.HIDDEN_KEYS.forEach { hidden ->
                assertFalse(hidden in keys, "$hidden must be hidden from GET /settings")
            }
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun `hidden internal and dedicated editor keys are excluded from settings and schema`(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val settingsKeys = responseJson(control.call("GET", "/settings").body)["settings"]!!.jsonArray
                .map { it.jsonObject["key"]!!.jsonPrimitive.content }.toSet()
            val schemaKeys = responseJson(control.call("GET", "/schema").body)["settings"]!!.jsonArray
                .map { it.jsonObject["key"]!!.jsonPrimitive.content }.toSet()
            val mustHide = listOf(
                "sidebar_library_pins",
                "base16_installed",
                "media_manager_sidebar",
                "tv_corner_spotlight_backdrop",
                "background_download_warning_ack",
                "scoped_player_pref_values",
            )
            mustHide.forEach { key ->
                assertFalse(key in settingsKeys, "$key must not be listed in GET /settings")
                assertFalse(key in schemaKeys, "$key must not be listed in GET /schema")
            }
            // Fork: Friends' activity is now a visible portable preference.
            assertTrue("friends_activity" in settingsKeys)
            assertTrue("friends_activity" in schemaKeys)
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun `port metadata is number and streaming options are labelled and validated`(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val byKey = responseJson(control.call("GET", "/settings").body)["settings"]!!.jsonArray
                .associate { it.jsonObject["key"]!!.jsonPrimitive.content to it.jsonObject }

            val port = byKey.getValue("remote_control_port")
            assertEquals("number", port["control"]!!.jsonPrimitive.content)
            assertEquals(1024.0, port["min"]!!.jsonPrimitive.double)
            assertEquals(65535.0, port["max"]!!.jsonPrimitive.double)
            assertEquals(1.0, port["step"]!!.jsonPrimitive.double)

            val streaming = byKey.getValue("streaming_services")
            assertEquals("orderedChecklist", streaming["control"]!!.jsonPrimitive.content)
            val options = streaming["options"]!!.jsonArray.associate {
                it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["label"]!!.jsonPrimitive.content
            }
            assertEquals("Netflix", options["8"])
            assertEquals("Disney+", options["337"])
            assertEquals("Max", options["1899"])

            // Server-side validation rejects unknown streaming service IDs and accepts valid IDs.
            assertEquals(400, control.call("POST", "/settings", """{"key":"streaming_services","value":["8","999999"]}""").status)
            assertEquals(200, control.call("POST", "/settings", """{"key":"streaming_services","value":["337","8"]}""").status)
            assertEquals(listOf("337", "8"), app.graph.data.deviceSettings.value(AppSettings.streamingServices))

            // Unknown tracker filter library IDs are rejected; clearing to [] succeeds.
            assertEquals(400, control.call("POST", "/settings", """{"key":"tracker_library_filter_ids_trakt","value":["unknown:99"]}""").status)
            assertEquals(200, control.call("POST", "/settings", """{"key":"tracker_library_filter_ids_trakt","value":[]}""").status)
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun `fixed controls emit allowed values and support nullable auto reset`(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val byKey = responseJson(control.call("GET", "/settings").body)["settings"]!!.jsonArray
                .associate { it.jsonObject["key"]!!.jsonPrimitive.content to it.jsonObject }

            // StoredNameSerializer enums expose allowed values.
            val epMode = byKey.getValue("episode_poster_mode")
            assertEquals("select", epMode["control"]!!.jsonPrimitive.content)
            assertTrue("seriesPoster" in epMode["allowed"]!!.jsonArray.map { it.jsonPrimitive.content })

            val cellQual = byKey.getValue("cellular_quality_preset")
            assertEquals("select", cellQual["control"]!!.jsonPrimitive.content)
            assertTrue(cellQual["nullable"]!!.jsonPrimitive.boolean)
            assertTrue(cellQual["allowed"]!!.jsonArray.isNotEmpty())

            // default_box_fit_mode emits integer options and accepts integer write.
            val boxFit = byKey.getValue("default_box_fit_mode")
            assertEquals("select", boxFit["control"]!!.jsonPrimitive.content)
            assertEquals("int", boxFit["type"]!!.jsonPrimitive.content)
            assertEquals(listOf(0, 1, 2), boxFit["allowed"]!!.jsonArray.map { it.jsonPrimitive.int })
            assertEquals(200, control.call("POST", "/settings", """{"key":"default_box_fit_mode","value":1}""").status)
            assertEquals(dev.edde746.mpv.engine.VideoFit.COVER, app.graph.data.deviceSettings.value(AppSettings.defaultBoxFitMode))

            // Nullable boolean and nullable enum can be set and reset back to null (Auto).
            assertEquals(200, control.call("POST", "/settings", """{"key":"allow_casting","value":false}""").status)
            assertEquals(false, app.graph.data.deviceSettings.value(AppSettings.allowCasting))
            assertEquals(200, control.call("POST", "/settings", """{"key":"allow_casting","value":null}""").status)
            assertNull(app.graph.data.deviceSettings.value(AppSettings.allowCasting))

            assertEquals(200, control.call("POST", "/settings", """{"key":"theme_mode","value":"oled"}""").status)
            assertEquals(com.edde746.plezy.settings.ThemeMode.OLED, app.graph.data.deviceSettings.value(AppSettings.themeMode))
            assertEquals(200, control.call("POST", "/settings", """{"key":"theme_mode","value":null}""").status)
            assertNull(app.graph.data.deviceSettings.value(AppSettings.themeMode))

            // Non-nullable setting rejects null.
            assertEquals(400, control.call("POST", "/settings", """{"key":"enable_hdr","value":null}""").status)

            // Colour setting metadata is color.
            assertEquals("color", byKey.getValue("subtitle_text_color")["control"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, byKey.getValue("allow_casting")["value"])
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun bulkSettingsAreAtomicAndUnknownKeysAreReported(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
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
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun settingsWriteRejectsValuesThatDoNotMatchTheirDeclaredTypes(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent(); val control = AppControl(app)
            val original = app.graph.data.deviceSettings.value(AppSettings.enableHdr)
            assertEquals(400, control.call("POST", "/settings", """{"key":"enable_hdr","value":"not a boolean"}""").status)
            assertEquals(original, app.graph.data.deviceSettings.value(AppSettings.enableHdr))
            assertEquals(400, control.call("POST", "/settings", """{"key":"library_quick_filters","value":"not a list"}""").status)
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun sectionGatesAndImportExportRespectTheLock(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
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
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun `settings import reports legacy sidebar choices as migrated`(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val document = """{"syncFormat":1,"updatedAt":"2026-01-01T00:00:00Z","updatedBy":"old","prefs":{"sidebar_library_pins":{"type":"stringList","value":["server:shows","server:movies"],"modifiedAt":"2026-01-01T00:00:00Z"},"sidebar_shortcuts":{"type":"stringList","value":["REQUESTS"],"modifiedAt":"2026-01-01T00:00:00Z"},"show_explore_tab":{"type":"bool","value":false,"modifiedAt":"2026-01-01T00:00:00Z"}}}"""

            val result = responseJson(AppControl(app).call("POST", "/settings/import", "{\"document\":$document}").body)

            assertEquals(setOf("sidebar_library_pins", "sidebar_shortcuts", "show_explore_tab"), result["migrated"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet())
            assertFalse(result["skipped"]!!.jsonArray.map { it.jsonPrimitive.content }.any { it.startsWith("sidebar_") || it == "show_explore_tab" })
            assertEquals(listOf("library:server:shows", "library:server:movies"), app.graph.data.deviceSettings.value(AppSettings.sidebarLayout)
                .filter { it.id.startsWith("library:") && it.visible }.map { it.id })
            assertFalse(app.graph.data.deviceSettings.value(AppSettings.sidebarLayout).single { it.id == SidebarLayout.EXPLORE }.visible)
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test
    fun `settings import restores hidden portable preferences and explains exclusions`(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val document = """{"syncFormat":1,"updatedAt":"2026-01-01T00:00:00Z","updatedBy":"old","prefs":{"friends_activity":{"type":"bool","value":true,"modifiedAt":"2026-01-01T00:00:00Z"},"base16_installed":{"type":"string","value":"[]","modifiedAt":"2026-01-01T00:00:00Z"},"scoped_player_pref_values":{"type":"string","value":"{}","modifiedAt":"2026-01-01T00:00:00Z"},"tv_corner_spotlight_backdrop":{"type":"bool","value":true,"modifiedAt":"2026-01-01T00:00:00Z"},"background_download_warning_ack":{"type":"bool","value":true,"modifiedAt":"2026-01-01T00:00:00Z"}}}"""

            val result = responseJson(AppControl(app).call("POST", "/settings/import", "{\"document\":$document}").body)

            assertEquals(3, result["applied"]!!.jsonPrimitive.int)
            assertEquals(true, app.graph.data.deviceSettings.value(AppSettings.friendsActivity))
            val reasons = result["skippedReasons"]!!.jsonObject
            assertTrue(reasons["tv_corner_spotlight_backdrop"]!!.jsonPrimitive.content.isNotBlank())
            assertTrue(reasons["background_download_warning_ack"]!!.jsonPrimitive.content.isNotBlank())
        } finally { app.close(); MainSwitch.reset() }
    }
}
