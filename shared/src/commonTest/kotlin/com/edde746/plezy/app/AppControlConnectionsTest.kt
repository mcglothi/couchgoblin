package com.edde746.plezy.app

import com.edde746.plezy.testmain.MainSwitch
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
import com.edde746.plezy.settings.SettingsSections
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
        val connections = ControlGate.Settings(LockGate.SETTINGS_CONNECTIONS)
        val settings = ControlGate.Settings(null)
        val advanced = ControlGate.Settings(SettingsSections.gate("advanced_settings"))
        assertTrue(controlGateBlocks(connections, locked, null))
        assertTrue(controlGateBlocks(settings, locked, null))
        assertTrue(controlGateBlocks(advanced, locked, null))

        val open = lock(open = true)
        assertFalse(controlGateBlocks(connections, open, null))
        assertFalse(controlGateBlocks(advanced, open, null))

        val gatesOff = lock(gates = mapOf(LockGate.SETTINGS to false, LockGate.SETTINGS_CONNECTIONS to false))
        assertFalse(controlGateBlocks(connections, gatesOff, null))
        assertFalse(controlGateBlocks(advanced, gatesOff, null))

        assertFalse(controlGateBlocks(connections, lock(setUp = false), null))
        assertFalse(controlGateBlocks(settings, lock(setUp = false), null))
    }

    @Test
    fun lockedRemoteEndpointsReturnForbiddenWithoutOpeningAPinPrompt(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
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
            assertEquals("{\"error\":\"Locked: unlock CouchGoblin first\",\"gate\":\"SETTINGS+SETTINGS_CONNECTIONS\"}", connections.body)
            assertEquals(403, settings.status)
            val lockRow = control.handle(ControlRequest("POST", "/settings", """{"key":"library_lock_gates","value":[]}"""))
            // Fails closed: while Settings is locked even an unknown or excluded key is 403, never a hint at what exists.
            assertEquals(403, lockRow.status)
        } finally {
            app.close()
            MainSwitch.reset()
        }
    }

    @Test
    fun provisioningStoresKeysButNeverReturnsThem(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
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
            MainSwitch.reset()
        }
    }
}
