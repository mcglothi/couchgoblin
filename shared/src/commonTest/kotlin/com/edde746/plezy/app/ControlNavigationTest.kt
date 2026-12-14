package com.edde746.plezy.app

import com.edde746.plezy.testmain.MainSwitch
import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.SidebarLayout
import com.edde746.plezy.presentation.navigation.SidebarLayoutKind
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.*

class ControlNavigationTest {
    @Test fun navigateAndSidebarUseTheRouter(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent(); val control = AppControl(app)
            val navigation = control.handle(ControlRequest("POST", "/navigate", """{"to":"search"}"""))
            assertEquals(200, navigation.status); assertEquals(Route.Search, app.navigator.current)
            val sidebar = control.handle(ControlRequest("GET", "/sidebar", null))
            assertEquals(200, sidebar.status); assertTrue(sidebar.body.contains("available"))
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test fun sidebarPinsApiReordersUnifiedLibraryLayoutWithoutDroppingOfflineKeys(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val data = testData().also { it.deviceSettings.set(AppSettings.sidebarLibraryPins, listOf("offline", "movies", "shows")) }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            val result = AppControl(app).handle(ControlRequest("POST", "/sidebar/pins", "{\"order\":[\"shows\",\"movies\"]}"))
            assertEquals(200, result.status)
            assertEquals(
                listOf("shows", "movies", "offline"),
                data.deviceSettings.value(AppSettings.sidebarLayout)
                    .filter { it.kind == SidebarLayoutKind.LIBRARY }
                    .mapNotNull { SidebarLayout.libraryKey(it.id) },
            )
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test fun unifiedSidebarRoundTripsAndRejectsStaleRevision(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val initial = control.handle(ControlRequest("GET", "/sidebar", null))
            assertEquals(200, initial.status)
            val snapshot = Json.parseToJsonElement(initial.body).jsonObject
            val revision = snapshot.getValue("revision").jsonPrimitive.content
            val items = snapshot.getValue("items").jsonArray.mapIndexed { index, item ->
                val row = item.jsonObject
                val visible = if (index == 0) "false" else row.getValue("visible").jsonPrimitive.content
                "{\"id\":\"${row.getValue("id").jsonPrimitive.content}\",\"visible\":$visible}"
            }.joinToString(",")
            val saved = control.handle(ControlRequest("POST", "/sidebar", "{\"revision\":$revision,\"items\":[$items]}"))
            assertEquals(200, saved.status)
            val stale = control.handle(ControlRequest("POST", "/sidebar", "{\"revision\":$revision,\"items\":[$items]}"))
            assertEquals(409, stale.status)
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test fun lockedSettingsNavigationLeavesCurrentRouteUntouched(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val data = testData().also {
            it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner")
            it.deviceSettings.set(AppSettings.libraryLockOwner, "owner")
        }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent(); val before = app.navigator.current
            val response = AppControl(app).handle(ControlRequest("POST", "/navigate", """{"to":"settings"}"""))
            assertEquals(403, response.status); assertTrue(response.body.contains("gate")); assertEquals(before, app.navigator.current)
        } finally { app.close(); MainSwitch.reset() }
    }
}
