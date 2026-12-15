package com.edde746.plezy.app

import com.edde746.plezy.testmain.MainSwitch
import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlin.test.*

class ControlMediaManagerTest {
    @Test fun emptyMediaManagerResponsesAndDeleteConfirmationValidation(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val data = testData().also { it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner") }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent(); val control = AppControl(app)
            assertEquals(200, control.handle(ControlRequest("POST", "/calendar", """{"from":"2026-01-01","to":"2026-01-02"}""")).status)
            assertEquals(200, control.handle(ControlRequest("GET", "/arr/queue", null)).status)
            assertEquals(200, control.handle(ControlRequest("GET", "/downloads/clients", null)).status)
            assertEquals(400, control.handle(ControlRequest("POST", "/arr/queue/remove", """{"service":"sonarr","id":1}""")).status)
            assertEquals(400, control.handle(ControlRequest("POST", "/downloads/remove", """{"service":"sabnzbd","id":"job-1"}""")).status)
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test fun lockedCalendarDoesNotNavigateOrFetch(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val data = testData().also {
            it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner")
            it.deviceSettings.set(AppSettings.libraryLockOwner, "owner")
            it.deviceSettings.set(AppSettings.libraryLockGates, listOf("CALENDAR=on"))
        }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent(); val before = app.navigator.current
            val response = AppControl(app).handle(ControlRequest("POST", "/calendar", """{"from":"2026-01-01","to":"2026-01-02"}"""))
            assertEquals(403, response.status); assertTrue(response.body.contains("gate")); assertEquals(before, app.navigator.current)
            assertEquals(Route.Home, app.navigator.current)
        } finally { app.close(); MainSwitch.reset() }
    }
}
