package com.edde746.plezy.app

import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlin.test.*

class ControlNavigationTest {
    @Test fun navigateAndSidebarUseTheRouter(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent(); val control = AppControl(app)
            val navigation = control.handle(ControlRequest("POST", "/navigate", """{"to":"search"}"""))
            assertEquals(200, navigation.status); assertEquals(Route.Search, app.navigator.current)
            val sidebar = control.handle(ControlRequest("GET", "/sidebar", null))
            assertEquals(200, sidebar.status); assertTrue(sidebar.body.contains("available"))
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test fun sidebarPinsApiReordersSavedLibraryPinsWithoutDroppingOfflineKeys(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = testData().also { it.deviceSettings.set(AppSettings.sidebarLibraryPins, listOf("offline", "movies", "shows")) }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            val result = AppControl(app).handle(ControlRequest("POST", "/sidebar/pins", "{\"order\":[\"shows\",\"movies\"]}"))
            assertEquals(200, result.status)
            assertEquals(listOf("shows", "movies", "offline"), data.deviceSettings.value(AppSettings.sidebarLibraryPins))
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test fun lockedSettingsNavigationLeavesCurrentRouteUntouched(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = testData().also {
            it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner")
            it.deviceSettings.set(AppSettings.libraryLockOwner, "owner")
        }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent(); val before = app.navigator.current
            val response = AppControl(app).handle(ControlRequest("POST", "/navigate", """{"to":"settings"}"""))
            assertEquals(403, response.status); assertTrue(response.body.contains("gate")); assertEquals(before, app.navigator.current)
        } finally { app.close(); Dispatchers.resetMain() }
    }
}
