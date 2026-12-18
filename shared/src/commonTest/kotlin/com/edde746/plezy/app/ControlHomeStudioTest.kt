package com.edde746.plezy.app

import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.testmain.MainSwitch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class ControlHomeStudioTest {
    @Test fun quickPinsAndViewOverridesAreValidatedAndVersioned() = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val api = AppControl(app)
            val pins = "/settings/pins"
            val pin = """{"key":"hide_spoilers","pinned":true}"""
            repeat(2) { assertEquals(200, api.call("POST", pins, pin).status) }
            assertEquals(listOf("hide_spoilers"), app.graph.data.deviceSettings.value(AppSettings.quickPins))
            assertEquals(400, api.call("POST", pins, pin.replace("hide_spoilers","unknown")).status)
            val revision = responseJson(api.call("GET", "/views").body)["revision"]
            val invalid = obj("revision" to revision, "views" to obj("buttons" to listOf("options", "options")))
            assertEquals(400, api.call("POST", "/views", invalid.toString()).status)
            val body = obj("revision" to revision, "views" to obj("libraries" to obj("movies" to obj("gap" to 4)), "cast" to false))
            assertEquals(200, api.call("POST", "/views", body.toString()).status)
            assertEquals(409, api.call("POST", "/views", body.toString()).status)
            val views = app.graph.data.deviceSettings.value(AppSettings.views)
            assertFalse(views.cast)
            assertEquals(mapOf("grid.gap" to 4, "library.poster" to 115),
                views.libraries.getValue("movies").overrides(mapOf("library.poster" to 115)))
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test fun roundTripRejectsStaleAndInvalidChanges() = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val api = AppControl(app)
            val path = "/home/studio"
            val initial = responseJson(api.call("GET", path).body)
            val theme = initial.getValue("themes").jsonArray.first().jsonObject.getValue("id")
            fun draft(limit: Int): String {
                val layout = obj("theme" to theme, "posters" to 85, "rows" to obj("rules" to obj(
                    "movies" to obj("filter" to "unwatched", "sort" to "title", "limit" to limit, "scale" to 125),
                )))
                return obj("revision" to initial["revision"], "layout" to layout, "designs" to listOf(
                    obj("name" to "Weekend", "layout" to layout),
                )).toString()
            }
            assertEquals(400, api.call("POST", path, draft(101)).status)
            assertEquals(200, api.call("POST", path, draft(10)).status)
            assertEquals(409, api.call("POST", path, draft(8)).status)
            val stored = app.graph.data.deviceSettings.value(AppSettings.homeStudio)
            assertEquals(10, stored.rows.rules["movies"]?.limit)
            assertEquals(stored.rows, stored.designs.single().layout.rows)
            assertEquals(theme.jsonPrimitive.content, app.graph.data.deviceSettings.value(AppSettings.base16Scheme))
            val updated = responseJson(api.call("GET", path).body)
            assertEquals(85, updated["layout"]!!.jsonObject["posters"]!!.jsonPrimitive.int)
        } finally { app.close(); MainSwitch.reset() }
    }
}
