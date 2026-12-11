package com.edde746.plezy.app

import com.edde746.plezy.arr.ArrConnections
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.servers.LibraryLockConfig
import com.edde746.plezy.servers.LibraryLockEligibility
import com.edde746.plezy.servers.LibraryLockState
import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlin.test.*

/** Fork: remote provisioning keeps credentials out of responses and scopes direct managers to the active profile. */
class AppControlConnectionsTest {
    private fun lock(gates: Map<LockGate, Boolean> = emptyMap(), open: Boolean = false, setUp: Boolean = true) = LibraryLockState(
        config = LibraryLockConfig(ownerProfileId = if (setUp) "owner" else null, gates = gates),
        activeProfileId = "owner",
        unlockedBy = if (open) "owner" else null,
        eligibility = LibraryLockEligibility.PROFILE_PIN,
        isInitialized = true,
    )

    @Test
    fun remoteSettingsAndConnectionsFollowTheCurrentLockWithoutPrompting() {
        val locked = lock()
        assertTrue(controlEndpointBlocked("GET", "/connections", locked))
        assertTrue(controlEndpointBlocked("POST", "/connections", locked))
        assertTrue(controlEndpointBlocked("GET", "/settings", locked))
        assertTrue(controlEndpointBlocked("POST", "/settings", locked, "advanced_settings"))
        assertTrue(controlEndpointBlocked("GET", "/backup", locked))

        val open = lock(open = true)
        assertFalse(controlEndpointBlocked("GET", "/connections", open))
        assertFalse(controlEndpointBlocked("POST", "/settings", open, "advanced_settings"))
        assertFalse(controlEndpointBlocked("GET", "/backup", open))

        val gatesOff = lock(gates = mapOf(LockGate.SETTINGS to false, LockGate.SETTINGS_CONNECTIONS to false))
        assertFalse(controlEndpointBlocked("GET", "/connections", gatesOff))
        assertFalse(controlEndpointBlocked("POST", "/settings", gatesOff, "advanced_settings"))
        assertTrue(controlEndpointBlocked("POST", "/settings", gatesOff, "library_lock_gates"))
        assertTrue(controlEndpointBlocked("GET", "/backup", gatesOff))

        assertFalse(controlEndpointBlocked("GET", "/connections", lock(setUp = false)))
        assertFalse(controlEndpointBlocked("GET", "/settings", lock(setUp = false)))
    }

    @Test
    fun lockedRemoteEndpointsReturnForbiddenWithoutOpeningAPinPrompt(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = testData()
        data.profiles.upsert(LocalProfile(id = "owner", displayName = "Owner", createdAt = 0))
        ProfileIdentity(data).setActiveProfileId("owner")
        data.deviceSettings.set(AppSettings.libraryLockOwner, "owner")
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val connections = control.handle(ControlRequest("GET", "/connections", null))
            val settings = control.handle(ControlRequest("GET", "/settings", null))
            assertEquals(403, connections.status)
            assertEquals("{\"error\":\"Locked: unlock CouchGoblin to change connections\"}", connections.body)
            assertEquals(403, settings.status)
        } finally {
            app.close()
            Dispatchers.resetMain()
        }
    }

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
