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
    private val appLocked = LibraryLockConfig(lockedKeys = setOf(adult), appPin = true)
    private val appHash = computePinHash("4321")

    private fun TestScope.harness(
        config: LibraryLockConfig = locked,
        active: com.edde746.plezy.profiles.Profile? = parentProfile,
        appPinHash: String? = null,
    ) = LockHarness(CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)), config, active, appPinHash = appPinHash)

    @Test
    fun eligibilityComesFromTheProfileAndANonAdminHomeUserNeverQualifies() {
        assertEquals(LibraryLockEligibility.PROFILE_PIN, libraryLockEligibility(parentProfile))
        assertEquals(LibraryLockEligibility.APP_PIN, libraryLockEligibility(parentProfile.copy(plexProtected = false)))
        assertEquals(LibraryLockEligibility.NOT_ADMIN, libraryLockEligibility(kidProfile))
        // A kid's Home user stays NOT_ADMIN however it is flagged otherwise: restricted or not, PIN or not.
        assertEquals(LibraryLockEligibility.NOT_ADMIN, libraryLockEligibility(kidProfile.copy(plexRestricted = true, plexProtected = false)))
        assertEquals(LibraryLockEligibility.APP_PIN, libraryLockEligibility(openLocalProfile))
        assertEquals(LibraryLockEligibility.PROFILE_PIN, libraryLockEligibility(openLocalProfile.copy(pinHash = computePinHash("1234"))))
        assertEquals(LibraryLockEligibility.NO_PROFILE, libraryLockEligibility(null))
    }

    @Test
    fun offByDefaultNothingIsGatedAndNoPinIsAsked() = runTest {
        // Libraries marked before (or a stray stored key) do nothing while the lock is off.
        val h = harness(LibraryLockConfig(lockedKeys = setOf(adult)), active = kidProfile)
        h.store.ensureInitialized()

        assertFalse(h.store.snapshot().config.isSetUp)
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)
        LockGate.entries.forEach { assertFalse(h.store.blocks(it), "$it") }
        LockGate.entries.forEach { assertTrue(h.store.authorize(it), "$it") }
        assertTrue(h.pinAskedFor.isEmpty())
        assertTrue(h.appPinAsks.isEmpty())
    }

    @Test
    fun theDefaultGatesMatchThePlan() {
        val on = LockGate.entries.filter { LibraryLockConfig().gateOn(it) }.toSet()
        assertEquals(
            setOf(
                LockGate.LIBRARIES, LockGate.SETTINGS, LockGate.SETTINGS_CONNECTIONS, LockGate.SETTINGS_PROFILES_AND_LOCK,
                LockGate.SEERR_MANAGE, LockGate.MEDIA_MANAGER, LockGate.DELETE_MEDIA,
            ),
            on,
        )
        assertEquals(setOf(LockGate.LIBRARIES, LockGate.SETTINGS_PROFILES_AND_LOCK), LockGate.entries.filter { it.alwaysOn }.toSet())
        // An always-on gate stays on even if storage says otherwise.
        assertTrue(LibraryLockConfig(gates = mapOf(LockGate.SETTINGS_PROFILES_AND_LOCK to false)).gateOn(LockGate.SETTINGS_PROFILES_AND_LOCK))
    }

    @Test
    fun aNonOwnerProfileAlwaysGetsEveryLockedLibrary() {
        fun state(active: String, by: String?, eligibility: LibraryLockEligibility = LibraryLockEligibility.PROFILE_PIN) =
            LibraryLockState(locked, active, by, eligibility, isInitialized = true)
        // Even a (forged) unlock recorded for the kid opens nothing: a non-admin is never unlocked.
        assertEquals(setOf(adult), state(kidProfile.id, kidProfile.id, LibraryLockEligibility.NOT_ADMIN).lockedOutKeys)
        assertEquals(setOf(adult), state(kidProfile.id, parentProfile.id, LibraryLockEligibility.NOT_ADMIN).lockedOutKeys)
        assertEquals(setOf(adult), state(parentProfile.id, null).lockedOutKeys)
        assertEquals(emptySet(), state(parentProfile.id, parentProfile.id).lockedOutKeys)
        // Not set up: nothing is gated, and a stray locked key stays shown.
        assertEquals(emptySet(), LibraryLockState(LibraryLockConfig(lockedKeys = setOf(adult)), parentProfile.id, null, isInitialized = true).lockedOutKeys)
    }

    @Test
    fun theKidsProfileCanNeitherUnlockNorIsAskedForAPin() = runTest {
        val h = harness(active = kidProfile)
        h.store.ensureInitialized()
        runCurrent()

        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, h.store.unlock())
        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, h.store.toggle())
        assertFalse(h.store.authorize(LockGate.SEERR_MANAGE))
        assertTrue(h.pinAskedFor.isEmpty())
        assertTrue(h.appPinAsks.isEmpty())
        assertFalse(h.store.setLocked(adult, false))
        assertFalse(h.store.setIdleMinutes(60))
        assertFalse(h.store.setGate(LockGate.SETTINGS, false))
        assertFalse(h.store.turnOff())
        assertEquals(locked, h.storage.config)
        assertEquals(setOf(adult), h.store.lockedOutKeys.value)
    }

    @Test
    fun theKidsProfileCannotUnlockEvenKnowingTheAppPin() = runTest {
        val h = harness(appLocked, active = kidProfile, appPinHash = appHash)
        h.appPins += "4321"
        h.store.ensureInitialized()

        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, h.store.unlock())
        assertTrue(h.appPinAsks.isEmpty())
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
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
    fun theOwnersPinOpensTheLockForTheOwnerOnly() = runTest {
        val h = harness()
        h.store.ensureInitialized()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)

        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(listOf(parentProfile.id), h.pinAskedFor)
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)
        runCurrent()
        assertEquals(emptySet(), h.store.lockedOutKeys.value)

        // Any change of profile closes it; coming back doesn't reopen it.
        h.active.value = kidProfile
        runCurrent()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
        h.active.value = parentProfile
        runCurrent()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
        assertNull(h.store.snapshot().unlockedBy)
    }

    @Test
    fun aWrongCancelledOrUncheckablePinKeepsTheLockClosed() = runTest {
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
        h.onProfilePin = { h.active.value = kidProfile }

        assertEquals(LibraryUnlockResult.CANCELLED, h.store.unlock())
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun theAppPinUnlocksAndAWrongOneAsksAgain() = runTest {
        val h = harness(appLocked, active = openLocalProfile, appPinHash = appHash)
        h.store.ensureInitialized()

        h.appPins += listOf("0000", "4321")
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(listOf(false, true), h.appPinAsks)
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)

        h.store.relock()
        h.appPins += listOf("9999", null)
        assertEquals(LibraryUnlockResult.CANCELLED, h.store.unlock())
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun aMissingAppPinHashFailsClosed() = runTest {
        val h = harness(appLocked, active = openLocalProfile, appPinHash = null)
        h.store.ensureInitialized()
        h.appPins += "4321"

        assertEquals(LibraryUnlockResult.FAILED, h.store.unlock())
        assertTrue(h.appPinAsks.isEmpty())
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun settingUpUsesTheProfilesOwnPinWhenItHasOne() = runTest {
        val h = harness(LibraryLockConfig())
        h.store.ensureInitialized()
        assertFalse(h.store.snapshot().config.isSetUp)

        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.toggle())
        assertEquals(listOf(parentProfile.id), h.pinAskedFor)
        assertEquals(parentProfile.id, h.storage.config.ownerProfileId)
        assertFalse(h.storage.config.appPin)
        assertNull(h.storage.pinHash)
        assertTrue(h.store.snapshot().unlocked)
    }

    @Test
    fun settingUpWithoutAProfilePinStoresAnAppPinHash() = runTest {
        val h = harness(LibraryLockConfig(), active = openLocalProfile)
        h.store.ensureInitialized()

        h.newAppPin = null
        assertEquals(LibraryUnlockResult.CANCELLED, h.store.setUp())
        assertFalse(h.storage.config.isSetUp)

        h.newAppPin = "4321"
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.setUp())
        assertTrue(h.storage.config.appPin)
        assertNull(h.storage.config.ownerProfileId)
        assertEquals(appHash, h.storage.pinHash)
        assertTrue(h.pinAskedFor.isEmpty())

        // The icon closes it, and the app PIN opens it again.
        assertEquals(LibraryUnlockResult.CANCELLED, h.store.toggle())
        assertFalse(h.store.snapshot().unlocked)
        h.appPins += "4321"
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.toggle())
    }

    @Test
    fun aNonAdminCannotSetTheLockUp() = runTest {
        val h = harness(LibraryLockConfig(), active = kidProfile)
        h.newAppPin = "4321"
        h.store.ensureInitialized()

        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, h.store.setUp())
        assertFalse(h.storage.config.isSetUp)
        assertNull(h.storage.pinHash)
    }

    @Test
    fun enablingAFreshLockUsesTheProfilesPinAndOpensIt() = runTest {
        val h = harness(LibraryLockConfig())
        h.store.ensureInitialized()

        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.setEnabled(true))
        assertEquals(parentProfile.id, h.storage.config.ownerProfileId)
        assertFalse(h.storage.config.appPin)
        assertTrue(h.store.snapshot().unlocked)
    }

    @Test
    fun disablingAClosedLockRequiresItsPinBeforeRemovingIt() = runTest {
        val h = harness()
        h.store.ensureInitialized()
        h.pinAnswer = LockPinResult.CANCELLED

        assertEquals(LibraryUnlockResult.CANCELLED, h.store.setEnabled(false))
        assertEquals(locked, h.storage.config)
        h.pinAnswer = LockPinResult.VERIFIED
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.setEnabled(false))
        assertEquals(LibraryLockConfig(), h.storage.config)
        assertNull(h.storage.pinHash)
    }

    @Test
    fun nonAdminCannotChangeTheMasterSwitch() = runTest {
        val off = harness(locked, active = kidProfile)
        off.store.ensureInitialized()
        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, off.store.setEnabled(false))
        assertEquals(locked, off.storage.config)
        assertTrue(off.pinAskedFor.isEmpty())
        assertTrue(off.appPinAsks.isEmpty())

        val on = harness(LibraryLockConfig(), active = kidProfile)
        on.store.ensureInitialized()
        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, on.store.setEnabled(true))
        assertEquals(LibraryLockConfig(), on.storage.config)
        assertTrue(on.pinAskedFor.isEmpty())
        assertTrue(on.appPinAsks.isEmpty())
    }

    @Test
    fun changingPinRequiresAnOpenLockAndUsesTheNewAppPin() = runTest {
        val h = harness()
        h.store.ensureInitialized()
        assertEquals(LibraryUnlockResult.CANCELLED, h.store.changePin())
        assertEquals(locked, h.storage.config)

        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        h.newAppPin = "9876"
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.changePin())
        assertTrue(h.storage.config.appPin)
        assertNull(h.storage.config.ownerProfileId)
        assertEquals(computePinHash("9876"), h.storage.pinHash)
        assertTrue(h.store.snapshot().unlocked)

        h.store.relock()
        h.appPins += "9876"
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
    }

    @Test
    fun usingProfilePinReplacesAnOpenAppPinOnlyForEligibleProfiles() = runTest {
        val h = harness(appLocked, appPinHash = appHash)
        h.store.ensureInitialized()
        h.appPins += "4321"
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.useProfilePin())
        assertEquals(parentProfile.id, h.storage.config.ownerProfileId)
        assertFalse(h.storage.config.appPin)
        assertNull(h.storage.pinHash)
        assertTrue(h.store.snapshot().unlocked)

        val noPin = harness(appLocked, active = openLocalProfile, appPinHash = appHash)
        noPin.store.ensureInitialized()
        noPin.appPins += "4321"
        assertEquals(LibraryUnlockResult.UNLOCKED, noPin.store.unlock())
        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, noPin.store.useProfilePin())
        assertEquals(appLocked, noPin.storage.config)
        assertEquals(appHash, noPin.storage.pinHash)
    }

    @Test
    fun leavingTheForegroundAlwaysRelocks() = runTest {
        val h = harness(locked.copy(idleMinutes = 60))
        h.store.unlock()

        h.foreground.value = false
        runCurrent()

        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun itRelocksAfterTheIdleTimeAndInputPostponesIt() = runTest {
        val h = harness(locked.copy(idleMinutes = 15))
        h.clock = { testScheduler.currentTime }
        h.store.unlock()

        advanceTimeBy(10 * 60_000L)
        h.store.noteActivity()
        advanceTimeBy(10 * 60_000L)
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)
        advanceTimeBy(6 * 60_000L)
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun noIdleTimeKeepsItOpenUntilClosed() = runTest {
        val h = harness(locked.copy(idleMinutes = 0))
        h.clock = { testScheduler.currentTime }
        h.store.unlock()

        advanceTimeBy(24 * 60 * 60_000L)
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun libraryGateAndIdleChangesNeedTheLockOpen() = runTest {
        val h = harness(LibraryLockConfig(ownerProfileId = parentProfile.id))
        h.store.ensureInitialized()
        assertFalse(h.store.setLocked(adult, true))
        assertFalse(h.store.setGate(LockGate.SEERR_REQUEST, true))
        assertFalse(h.store.setIdleMinutes(5))

        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertTrue(h.store.setLocked(adult, true))
        assertTrue(h.store.setGate(LockGate.SEERR_REQUEST, true))
        assertTrue(h.store.setIdleMinutes(5))
        assertEquals(LibraryLockConfig(setOf(adult), parentProfile.id, idleMinutes = 5, gates = mapOf(LockGate.SEERR_REQUEST to true)), h.storage.config)
        // Open: the owner still sees it.
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)

        h.store.relock()
        assertEquals(setOf(adult), h.store.snapshot().lockedOutKeys)
        assertTrue(h.store.blocks(LockGate.SEERR_REQUEST))
    }

    @Test
    fun alwaysOnGatesCannotBeTurnedOff() = runTest {
        val h = harness()
        h.store.unlock()

        assertFalse(h.store.setGate(LockGate.LIBRARIES, false))
        assertFalse(h.store.setGate(LockGate.SETTINGS_PROFILES_AND_LOCK, false))
        assertEquals(emptyMap(), h.storage.config.gates)
    }

    @Test
    fun turningOffRemovesEverythingIncludingTheAppPin() = runTest {
        val h = harness(appLocked.copy(idleMinutes = 5, gates = mapOf(LockGate.SETTINGS to false)), active = openLocalProfile, appPinHash = appHash)
        h.store.ensureInitialized()
        assertFalse(h.store.turnOff())

        h.appPins += "4321"
        h.store.unlock()
        assertTrue(h.store.turnOff())
        assertEquals(LibraryLockConfig(), h.storage.config)
        assertNull(h.storage.pinHash)
        assertFalse(h.store.blocks(LockGate.SETTINGS))
        assertEquals(emptySet(), h.store.snapshot().lockedOutKeys)
    }

    @Test
    fun authorizeAsksForThePinOnlyWhenTheGateIsClosed() = runTest {
        val h = harness()
        h.store.ensureInitialized()

        // SEERR_REQUEST is off by default: no PIN.
        assertTrue(h.store.authorize(LockGate.SEERR_REQUEST))
        assertTrue(h.pinAskedFor.isEmpty())

        h.pinAnswer = LockPinResult.CANCELLED
        assertFalse(h.store.authorize(LockGate.DELETE_MEDIA))
        h.pinAnswer = LockPinResult.VERIFIED
        assertTrue(h.store.authorize(LockGate.DELETE_MEDIA))
        assertEquals(2, h.pinAskedFor.size)
        // Open now: no more asking.
        assertTrue(h.store.authorize(LockGate.SEERR_MANAGE))
        assertEquals(2, h.pinAskedFor.size)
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
        // A local profile with a PIN (anyone can make one) doesn't take the lock over.
        assertEquals(LibraryUnlockResult.NOT_OWNER, h.store.unlock())
        h.active.value = kidProfile
        assertEquals(LibraryUnlockResult.NOT_ELIGIBLE, h.store.unlock())

        h.active.value = parentProfile
        assertEquals(LibraryUnlockResult.UNLOCKED, h.store.unlock())
        assertEquals(parentProfile.id, h.storage.config.ownerProfileId)
    }

    @Test
    fun aPinChangeFinishedAfterTheLockClosedChangesNothing() = runTest {
        val h = harness(appLocked, active = openLocalProfile, appPinHash = appHash)
        h.store.ensureInitialized()
        h.appPins += "4321"
        h.store.unlock()
        h.newAppPin = "9999"
        h.onNewAppPin = { h.store.relock() }

        assertEquals(LibraryUnlockResult.CANCELLED, h.store.changePin())
        assertEquals(appHash, h.storage.pinHash)
        assertEquals(appLocked, h.storage.config)
    }
}
