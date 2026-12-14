package com.edde746.plezy.app

import com.edde746.plezy.testmain.MainSwitch
import com.edde746.plezy.arr.ArrConnections
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.monitoring.MonitorService
import com.edde746.plezy.monitoring.ServiceConnections
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlin.test.*

class ControlConnectionsTest {
    @Test fun connectionCredentialModesAreWriteOnly(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val data = testData().also { it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner") }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val requests = listOf(
                Triple("sonarr", """{"service":"sonarr","url":"https://sonarr.example","apiKey":"arr-key-secret"}""", "arr-key-secret"),
                Triple("nzbget", """{"service":"nzbget","url":"https://nzbget.example","username":"download-user","password":"download-password"}""", "download-password"),
                Triple("deluge", """{"service":"deluge","url":"https://deluge.example","password":"deluge-password"}""", "deluge-password"),
            )
            for ((service, body, secret) in requests) {
                val set = control.handle(ControlRequest("POST", "/connections", body))
                val tested = control.handle(ControlRequest("POST", "/connections/test", """{"service":"$service"}"""))
                assertEquals(200, set.status)
                assertEquals(200, tested.status)
                assertFalse(set.body.contains(secret)); assertFalse(tested.body.contains(secret))
            }
            val listed = control.handle(ControlRequest("GET", "/connections", null))
            assertEquals(200, listed.status)
            assertTrue(listed.body.contains("sonarr") && listed.body.contains("nzbget") && listed.body.contains("deluge"))
            assertFalse(listed.body.contains("apiKey"))
            for (secret in listOf("arr-key-secret", "download-user", "download-password", "deluge-password")) assertFalse(listed.body.contains(secret))
            assertEquals("arr-key-secret", ArrConnections(app.graph.secrets, "owner").get(ArrService.SONARR)?.apiKey)
            assertEquals("download-password", ServiceConnections(app.graph.secrets, "owner").get(MonitorService.NZBGET)?.password)
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test fun lockedConnectionsDoNotStoreRequestedConnection(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val data = testData().also {
            it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner")
            it.deviceSettings.set(AppSettings.libraryLockOwner, "owner")
        }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            val response = AppControl(app).handle(ControlRequest("POST", "/connections", """{"service":"sonarr","url":"https://sonarr.example","apiKey":"blocked-key"}"""))
            assertEquals(403, response.status); assertTrue(response.body.contains("gate"))
            assertNull(ArrConnections(app.graph.secrets, "owner").get(ArrService.SONARR))
            assertFalse(response.body.contains("blocked-key"))
        } finally { app.close(); MainSwitch.reset() }
    }
}
