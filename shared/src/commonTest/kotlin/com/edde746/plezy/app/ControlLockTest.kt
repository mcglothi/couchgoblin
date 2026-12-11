package com.edde746.plezy.app

import com.edde746.plezy.profiles.computePinHash
import com.edde746.plezy.servers.LibraryLockConfig
import com.edde746.plezy.servers.LibraryLockStore
import com.edde746.plezy.servers.LockHarness
import com.edde746.plezy.servers.RemoteUnlockResult
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Fork: remote PIN unlocks share the persisted attempt guard and never use the interactive PIN pad. */
class ControlLockTest {
    @Test
    fun remoteAppPinUnlocksAndPersistsLockout(): Unit = runTest {
        val harness = LockHarness(backgroundScope, LibraryLockConfig(appPin = true), appPinHash = computePinHash("2468"))
        harness.store.ensureInitialized()
        assertIs<RemoteUnlockResult.Unlocked>(harness.store.unlockWithPin("2468"))
        harness.store.relock()
        repeat(4) { assertIs<RemoteUnlockResult.Incorrect>(harness.store.unlockWithPin("bad")) }
        assertIs<RemoteUnlockResult.LockedOut>(harness.store.unlockWithPin("bad"))

        val second = LibraryLockStore(harness.storage, harness.active, harness.profiles, harness.pins, harness.foreground, { harness.clock() }, backgroundScope)
        second.ensureInitialized()
        assertIs<RemoteUnlockResult.LockedOut>(second.unlockWithPin("2468"))
    }

    @Test
    fun lockEndpointsHidePinMaterialGateChangesAndExposeLockout(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (app, control) = lockedControl()
        try {
            runCurrent()
            val status = control.call("GET", "/lock").body
            assertFalse(status.contains("2468") || status.contains(computePinHash("2468")) || status.contains("attempt"))
            val before = app.graph.data.deviceSettings.value(com.edde746.plezy.settings.AppSettings.libraryLockGates)
            assertEquals(403, control.call("POST", "/lock/gates", """{"gates":{"SETTINGS":false}}""").status)
            assertEquals(before, app.graph.data.deviceSettings.value(com.edde746.plezy.settings.AppSettings.libraryLockGates))
            repeat(4) { assertEquals(403, control.call("POST", "/lock/unlock", """{"pin":"bad"}""").status) }
            val lockedOut = control.call("POST", "/lock/unlock", """{"pin":"bad"}""")
            assertEquals(429, lockedOut.status); assertTrue(lockedOut.body.contains("retryAfterSeconds"))
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun correctPinUnlocksThenAllowsNonPermanentGateChangesAndRelocks(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val (app, control) = lockedControl()
        try {
            runCurrent()
            val unlocked = control.call("POST", "/lock/unlock", """{"pin":"2468"}""")
            assertEquals(200, unlocked.status); assertTrue(unlocked.body.contains("\"unlocked\":true"))
            assertEquals(200, control.call("POST", "/lock/gates", """{"gates":{"SETTINGS":false}}""").status)
            assertTrue(app.graph.data.deviceSettings.value(com.edde746.plezy.settings.AppSettings.libraryLockGates).contains("SETTINGS=off"))
            assertEquals(400, control.call("POST", "/lock/gates", """{"gates":{"LIBRARIES":false}}""").status)
            // One bad value: nothing written, not even the valid entry before it.
            assertEquals(400, control.call("POST", "/lock/libraries", """{"libraries":{"s1:a":true,"s1:b":"yes"}}""").status)
            assertFalse("s1:a" in app.servers.libraryLocks.snapshot().config.lockedKeys)
            assertEquals(200, control.call("POST", "/lock/libraries", """{"libraries":{"s1:a":true}}""").status)
            assertTrue("s1:a" in app.servers.libraryLocks.snapshot().config.lockedKeys)
            // Same for /libraries: a malformed order means the hidden change doesn't land either.
            assertEquals(400, control.call("POST", "/libraries", """{"hidden":{"s1:x":true},"order":"nope"}""").status)
            assertFalse("s1:x" in app.servers.hiddenLibraries.chosenKeys)
            val relocked = control.call("POST", "/lock/lock")
            assertEquals(200, relocked.status); assertTrue(relocked.body.contains("\"locked\":true"))
        } finally { app.close(); Dispatchers.resetMain() }
    }
}
