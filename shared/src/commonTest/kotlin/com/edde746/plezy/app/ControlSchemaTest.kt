package com.edde746.plezy.app

import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControlSchemaTest {
    @Test
    fun schemaIsVersionTwoAndDescribesTheActualRouteAndSettingRegistries(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val schema = responseJson(control.call("GET", "/schema").body)
            assertEquals(2, schema["version"]!!.jsonPrimitive.content.toInt())
            val excluded = setOf("remote_control", "remote_control_name")
            val settings = schema["settings"]!!.jsonArray.map { it.jsonObject }
            assertTrue(settings.isNotEmpty())
            settings.forEach { row ->
                assertTrue(listOf("key", "type", "default", "section", "gate").all(row::containsKey))
                val key = row["key"]!!.jsonPrimitive.content
                assertFalse(key.startsWith("library_lock") || key.startsWith("settings_sync") || key in excluded)
            }
            val routes = schema["endpoints"]!!.jsonArray.map { it.jsonObject }
                .map { it["method"]!!.jsonPrimitive.content to it["path"]!!.jsonPrimitive.content }.toSet()
            assertEquals(control.routes.map { it.method to it.path }.toSet(), routes)
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun schemaOmitsSettingValuesWhileSettingsAreLocked(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (app, control) = lockedControl()
        try {
            runCurrent()
            val settings = responseJson(control.call("GET", "/schema").body)["settings"]!!.jsonArray.map { it.jsonObject }
            assertTrue(settings.isNotEmpty())
            assertTrue(settings.none { "value" in it })
        } finally { app.close(); Dispatchers.resetMain() }
    }
}
