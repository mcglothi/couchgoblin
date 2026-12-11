package com.edde746.plezy.app

import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlin.test.*

class ControlDiagnosticsTest {
    @Test fun diagnosticsAreAvailableThroughTheRouter(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val response = AppControl(app).handle(ControlRequest("GET", "/diagnostics", null))
            assertEquals(200, response.status); assertTrue(response.body.contains("appVersion")); assertTrue(response.body.contains("servers"))
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test fun lockedLogsReturnGateBeforeReadingThem(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = testData().also {
            it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner")
            it.deviceSettings.set(AppSettings.libraryLockOwner, "owner")
        }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            val response = AppControl(app).handle(ControlRequest("POST", "/logs", """{"lines":1}"""))
            assertEquals(403, response.status); assertTrue(response.body.contains("gate"))
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test fun logsRedactASyncTokenSetAfterTheLineWasWritten(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val token = "zq9-sync-token-never-shown-7731"
            com.edde746.plezy.log.Log.w("RedactProbe") { "probe-marker $token" }
            control.handle(ControlRequest("POST", "/sync/token", """{"token":"$token"}"""))
            val logs = control.handle(ControlRequest("POST", "/logs", """{"lines":500}"""))
            assertEquals(200, logs.status)
            assertTrue(logs.body.contains("probe-marker"), "the probe line must be in the buffer, or this test proves nothing")
            assertFalse(logs.body.contains(token))
        } finally { app.close(); Dispatchers.resetMain() }
    }
}
