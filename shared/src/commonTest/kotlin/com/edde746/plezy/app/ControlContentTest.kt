package com.edde746.plezy.app

import com.edde746.plezy.testmain.MainSwitch
import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.presentation.navigation.excludedFromPlay
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.profiles.computePinHash
import com.edde746.plezy.settings.AppSettings
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlin.test.*

class ControlContentTest {
    private class MutableClock(var millis: Long) : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(millis)
    }

    @Test fun profilePinIsNeverEchoedAndLockoutSurvivesANewControl(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val clock = MutableClock(1_000_000)
        val data = testData().also {
            it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0))
            it.profiles.upsert(LocalProfile("kid", "Kid", pinHash = computePinHash("2468"), createdAt = 1))
            ProfileIdentity(it).setActiveProfileId("owner")
        }
        val app = AppSession(testGraph(data, clock = clock), FakeAppPlatform())
        try {
            runCurrent(); val control = AppControl(app)
            val replies = (1..5).map { control.handle(ControlRequest("POST", "/profiles/switch", """{"id":"kid","pin":"0000"}""")) }
            assertTrue(replies.all { it.status == 403 })
            val locked = control.handle(ControlRequest("POST", "/profiles/switch", """{"id":"kid","pin":"2468"}"""))
            assertEquals(429, locked.status); assertTrue(locked.body.contains("retryAfterSeconds"))
            val reloadedControl = AppControl(app)
            assertEquals(429, reloadedControl.handle(ControlRequest("POST", "/profiles/switch", """{"id":"kid","pin":"2468"}""")).status)
            for (body in replies.map { it.body } + locked.body) { assertFalse(body.contains("0000")); assertFalse(body.contains("2468")) }
            clock.millis += 30_000
            val switched = reloadedControl.handle(ControlRequest("POST", "/profiles/switch", """{"id":"kid","pin":"2468"}"""))
            assertEquals(200, switched.status); assertEquals("kid", app.profiles.active.value?.id); assertFalse(switched.body.contains("2468"))
        } finally { app.close(); MainSwitch.reset() }
    }

    @Test fun lockedLibraryFilterAndSettingsGateKeepProtectedContentOutOfReach(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val data = testData().also {
            it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner")
            it.deviceSettings.set(AppSettings.libraryLockOwner, "owner")
        }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            assertTrue(excludedFromPlay("server:private", emptySet(), setOf("server:private")))
            assertTrue(excludedFromPlay(null, emptySet(), setOf("server:private")))
            assertFalse(excludedFromPlay("server:public", emptySet(), setOf("server:private")))
            val response = AppControl(app).handle(ControlRequest("POST", "/libraries", """{"hidden":{}}"""))
            assertEquals(403, response.status); assertTrue(response.body.contains("gate"))
        } finally { app.close(); MainSwitch.reset() }
    }
}
