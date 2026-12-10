package com.edde746.plezy.servers

import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.computePinHash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryLockStoreTest {
    private val adult = "server_1:2"
    private val locked = LibraryLockConfig(lockedKeys = setOf(adult), ownerProfileId = parentProfile.id)

    private fun TestScope.harness(config: LibraryLockConfig = locked, active: com.edde746.plezy.profiles.Profile? = parentProfile) =
        LockHarness(CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)), config, active)

    @Test
    fun onlyAPinProtectedAdminOrLocalProfileWithAPinMayOwnLocks() {
        assertEquals(LibraryLockEligibility.ELIGIBLE, libraryLockEligibility(parentProfile))
        assertEquals(LibraryLockEligibility.NOT_ADMIN, libraryLockEligibility(kidProfile))
        // A kid's Home user stays NOT_ADMIN however it is flagged otherwise: restricted or not, PIN or not.
        assertEquals(LibraryLockEligibility.NOT_ADMIN, libraryLockEligibility(kidProfile.copy(plexRestricted = true, plexProtected = false)))
        assertEquals(LibraryLockEligibility.NEEDS_PIN, libraryLockEligibility(parentProfile.copy(plexProtected = false)))
        assertEquals(LibraryLockEligibility.NEEDS_PIN, libraryLockEligibility(openLocalProfile))
        assertEquals(LibraryLockEligibility.ELIGIBLE, libraryLockEligibility(openLocalProfile.copy(pinHash = computePinHash("1234"))))
        assertEquals(LibraryLockEligibility.NO_PROFILE, libraryLockEligibility(null))
    }

    @Test
    fun aNonOwnerProfileAlwaysGetsEveryLockedLibrary() {
        // Even a (forged) unlock recorded for the kid opens nothing: only the owner's own unlock does.
        assertEquals(setOf(adult), lockedOutLibraryKeys(locked, kidProfile.id, unlockedBy = kidProfile.id))
        assertEquals(setOf(adult), lockedOutLibraryKeys(locked, kidProfile.id, unlockedBy = parentProfile.id))
        assertEquals(setOf(adult), lockedOutLibraryKeys(locked, parentProfile.id, unlockedBy = null))
        assertEquals(emptySet(), lockedOutLibraryKeys(locked, parentProfile.id, unlockedBy = parentProfile.id))
        // No owner: nothing unlocks a stray locked key.
        assertEquals(setOf(adult), lockedOutLibraryKeys(locked.copy(ownerProfileId = null), parentProfile.id, parentProfile.id))
    }

    @Test
    fun theKidsProfileCanNeitherUnlockNorIsAskedForAPin() = runTest {
        val h = harness(active = kidProfile)
        h.store.ensureInitialized()
        runCurrent()

        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, h.store.unlock())
        assertTrue(h.pinAskedFor.isEmpty())
        assertFalse(h.store.setLocked(adult, false))
        assertFalse(h.store.setRelockMinutes(60))
        assertEquals(locked, h.storage.config)
        assertEquals(setOf(adult), h.store.lockedOutKeys.value)
    }

    @Test
    fun anotherAdminCapableProfileIsNotTheOwnerAndCannotUnlock() = runTest {
        val other = LocalProfile(id = "local-other", displayName = "Other", pinHash = computePinHash("1111"), createdAt = 0)
        val h = harness(active = other)
        h.profiles.value = listOf(parentProfile, kidProfile, other)
        h.store.ensureInitialized()

        assertEquals(LibraryUnlockResult.NOT_OWNER, h.store.unlock())
        assertTrue(h.pinAskedFor.isEmpty())
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun theOwnersPinOpensTheLocksForTheOwnerOnly() = runTest {
        val h = harness()
        h.store.ensureInitialized()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)

        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(listOf(parentProfile.id), h.pinAskedFor)
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)
        runCurrent()
        assertEquals(emptySet(), h.store.lockedOutKeys.value)

        // Handing the device to the kid closes the locks; coming back doesn't reopen them.
        h.active.value = kidProfile
        runCurrent()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
        h.active.value = parentProfile
        runCurrent()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
        assertNull(h.store.snapshot().unlockedBy)
    }

    @Test
    fun aWrongCancelledOrUncheckablePinKeepsTheLocksClosed() = runTest {
        val h = harness()
        h.store.ensureInitialized()

        h.pinAnswer = LockPinResult.CANCELLED
        assertEquals(LibraryUnlockResult.CANCELLED, h.store.unlock())
        // No network for plex.tv: fail closed.
        h.pinAnswer = LockPinResult.FAILED
        assertEquals(LibraryUnlockResult.FAILED, h.store.unlock())
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun aPinAcceptedAfterTheProfileChangedOpensNothing() = runTest {
        val h = harness()
        h.store.ensureInitialized()
        var verify: suspend () -> Unit = {}
        val store = LibraryLockStore(
            h.storage, h.active, h.profiles,
            verifyPin = {
                verify()
                LockPinResult.VERIFIED
            },
            h.foreground, { 0L }, CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        )
        verify = { h.active.value = kidProfile }

        assertEquals(LibraryUnlockResult.CANCELLED, store.unlock())
        assertEquals(setOf(adult), store.snapshot().lockedOutKeys)
    }

    @Test
    fun relockingWhenTheAppClosesIsTheDefault() = runTest {
        val h = harness()
        h.store.unlock()

        h.foreground.value = false
        runCurrent()

        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun aTimedUnlockSurvivesTheBackgroundUntilItRunsOut() = runTest {
        val h = harness(locked.copy(relockMinutes = 15))
        h.store.unlock()

        h.foreground.value = false
        runCurrent()
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)

        // Back after 16 minutes of wall clock: relocked on return.
        h.now = 16 * 60_000L
        h.foreground.value = true
        runCurrent()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)

        // In the foreground the timer relocks.
        h.store.unlock()
        advanceTimeBy(14 * 60_000L)
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)
        advanceTimeBy(2 * 60_000L)
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun theFirstLockMakesItsProfileTheOwnerAndTheLastFreesIt() = runTest {
        val h = harness(LibraryLockConfig())
        h.store.ensureInitialized()
        assertFalse(h.store.setLocked(adult, true))

        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertTrue(h.store.setLocked(adult, true))
        assertEquals(LibraryLockConfig(setOf(adult), parentProfile.id), h.storage.config)
        // Unlocked: the owner still sees it.
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)

        h.store.relock()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
        assertFalse(h.store.setLocked(adult, false))

        h.store.unlock()
        assertTrue(h.store.setLocked(adult, false))
        assertEquals(LibraryLockConfig(), h.storage.config)
    }

    @Test
    fun aMissingOwnerIsTakenOverOnlyByAPlexHomeAdminWithItsPin() = runTest {
        val gone = locked.copy(ownerProfileId = "plex-home-acct-9-cccccccccccccccc")
        val local = LocalProfile(id = "local-pin", displayName = "Kid's own", pinHash = computePinHash("2222"), createdAt = 0)
        val h = harness(gone, active = local)
        h.profiles.value = listOf(parentProfile, kidProfile, local)
        h.store.ensureInitialized()
        runCurrent()

        assertTrue(h.store.snapshot().ownerMissing)
        // A local profile with a PIN (anyone can make one) doesn't take the locks over.
        assertEquals(LibraryUnlockResult.NOT_OWNER, h.store.unlock())
        h.active.value = kidProfile
        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, h.store.unlock())

        h.active.value = parentProfile
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(parentProfile.id, h.storage.config.ownerProfileId)
    }
}
