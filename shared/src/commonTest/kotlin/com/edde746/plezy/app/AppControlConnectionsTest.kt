package com.edde746.plezy.app

import com.edde746.plezy.arr.ArrConnections
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlin.test.*

/** Fork: remote provisioning keeps credentials out of responses and scopes direct managers to the active profile. */
class AppControlConnectionsTest {
    @Test
    fun provisioningStoresKeysButNeverReturnsThem(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = testData()
        data.profiles.upsert(LocalProfile(id = "a", displayName = "Ann", createdAt = 0))
        ProfileIdentity(data).setActiveProfileId("a")
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            assertNotNull(app.profiles.active.value)
            val control = AppControl(app)
            for (service in listOf("sonarr", "radarr")) {
                val answer = control.handle(ControlRequest("POST", "/connections", """{"service":"$service","url":"https://arr.example/$service/","apiKey":"private-test-key"}"""))
                assertEquals(200, answer.status)
                assertFalse(answer.body.contains("private-test-key"))
                assertFalse(answer.body.contains("apiKey"))
            }
            val stored = ArrConnections(app.graph.secrets, "a").get(ArrService.SONARR)
            assertEquals("private-test-key", stored?.apiKey)
            val other = ArrConnections(app.graph.secrets, "b").get(ArrService.SONARR)
            assertNull(other)
            val answer = control.handle(ControlRequest("GET", "/connections", null))
            assertEquals(200, answer.status)
            assertTrue(answer.body.contains("https://arr.example/sonarr"))
            assertFalse(answer.body.contains("private-test-key"))
            assertFalse(answer.body.contains("apiKey"))
            val invalid = control.handle(ControlRequest("POST", "/connections", """{"service":"sonarr","url":"https://user:private-test-key@arr.example","apiKey":"private-test-key"}"""))
            assertEquals(400, invalid.status)
            assertFalse(invalid.body.contains("private-test-key"))
        } finally {
            app.close()
            Dispatchers.resetMain()
        }
    }
}
