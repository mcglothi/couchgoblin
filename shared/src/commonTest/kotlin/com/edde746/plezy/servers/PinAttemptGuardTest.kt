package com.edde746.plezy.servers

import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.computePinHash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PinAttemptGuardTest {
    private val locked = LibraryLockConfig(appPin = true)
    private val hash = computePinHash("4321")

    private fun TestScope.harness() = LockHarness(
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        config = locked,
        activeProfile = openLocalProfile,
        appPinHash = hash,
    )

    @Test
    fun fourWrongPinsThenTheRightOneUnlockAndResetTheGuard() = runTest {
        val h = harness()
        h.appPins += listOf("0000", "0000", "0000", "0000", "4321")

        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(PinAttempts(), h.storage.pinAttempts)
        assertFalse(h.appPinErrors.any { it?.startsWith("Too many") == true })
    }

    @Test
    fun fifthWrongPinLocksOutAndDoesNotCheckOrCountPinsSubmittedDuringTheWait() = runTest {
        val h = harness()
        h.appPins += listOf("0000", "0000", "0000", "0000", "0000", "4321", null)

        assertEquals(LibraryUnlockResult.CANCELLED, h.store.unlock())
        assertEquals(PinAttempts(failures = 5, lockedUntilMillis = 30_000), h.storage.pinAttempts)
        assertTrue(h.appPinErrors.any { it == "Too many wrong PINs. Try again in 30 s" })

        h.now = 30_000
        h.appPins += "4321"
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(PinAttempts(), h.storage.pinAttempts)
    }

    @Test
    fun lockoutsEscalateAndCapAtFifteenMinutes() {
        val guard = PinAttemptGuard()
        var now = 0L
        repeat(5) { guard.recordFailure(now) }
        assertEquals(30_000, guard.remainingMillis(now))

        val expected = listOf(60_000L, 120_000L, 240_000L, 480_000L, 900_000L, 900_000L)
        expected.forEach { wait ->
            now += guard.remainingMillis(now)
            guard.recordFailure(now)
            assertEquals(wait, guard.remainingMillis(now))
        }
    }

    @Test
    fun persistedLockoutSurvivesANewStoreAndClockRollbackIsClamped() = runTest {
        val h = harness()
        h.appPins += listOf("0000", "0000", "0000", "0000", "0000", null)
        assertEquals(LibraryUnlockResult.CANCELLED, h.store.unlock())

        val restarted = LibraryLockStore(
            storage = h.storage,
            activeProfile = h.active,
            profiles = h.profiles,
            pins = h.pins,
            foreground = h.foreground,
            nowMillis = { h.clock() },
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        )
        restarted.ensureInitialized()
        h.appPins.addLast(null)
        assertEquals(LibraryUnlockResult.CANCELLED, restarted.unlock())
        assertEquals("Too many wrong PINs. Try again in 30 s", h.appPinErrors.last())

        h.now = 0
        h.storage.pinAttempts = PinAttempts(5, PinAttemptGuard.MAX_LOCKOUT_MILLIS * 2)
        val clamped = LibraryLockStore(
            storage = h.storage,
            activeProfile = h.active,
            profiles = h.profiles,
            pins = h.pins,
            foreground = h.foreground,
            nowMillis = { h.clock() },
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        )
        clamped.ensureInitialized()
        h.appPins.addLast(null)
        assertEquals(LibraryUnlockResult.CANCELLED, clamped.unlock())
        assertEquals(PinAttempts(5, PinAttemptGuard.MAX_LOCKOUT_MILLIS), h.storage.pinAttempts)
    }

    @Test
    fun localProfilePinRetriesAreGuardedInsideTheProfileServiceLoop() = runTest {
        val owner = LocalProfile(id = "local-owner", displayName = "Owner", pinHash = computePinHash("2468"), createdAt = 0)
        val h = LockHarness(
            CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            config = LibraryLockConfig(ownerProfileId = owner.id),
            activeProfile = owner,
            allProfiles = listOf(owner),
        )
        h.profilePins += listOf("0000", "0000", "0000", "0000", "0000", "2468", null)

        assertEquals(LibraryUnlockResult.CANCELLED, h.store.unlock())
        assertEquals(PinAttempts(5, 30_000), h.storage.pinAttempts)
        assertTrue(h.profilePinErrors.any { it == "Too many wrong PINs. Try again in 30 s" })

        h.now = 30_000
        h.profilePins += "2468"
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(PinAttempts(), h.storage.pinAttempts)
    }
}
