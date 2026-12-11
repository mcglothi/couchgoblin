package com.edde746.plezy.servers

import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.PlexHomeProfile
import com.edde746.plezy.profiles.Profile
import com.edde746.plezy.profiles.computePinHash
import com.edde746.plezy.profiles.verifyPin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.edde746.plezy.strings.T

/**
 * Fork: what the app lock's PIN protects. One entry per gate: [defaultOn] is the fresh setting, [alwaysOn] gates can't be
 * turned off (the "Requires PIN" libraries themselves, and the lock's own settings), [section] marks a part of Settings
 * gated on its own while [SETTINGS] as a whole is off. Adding a gate is one line here plus its check where the feature
 * lives.
 */
enum class LockGate(val defaultOn: Boolean, val alwaysOn: Boolean = false, val section: Boolean = false) {
    /** The libraries marked "Requires PIN": out of sight everywhere while locked. */
    LIBRARIES(defaultOn = true, alwaysOn = true),

    /** Every Settings page. While off, the sections below gate their own pages. */
    SETTINGS(defaultOn = true),
    SETTINGS_APPEARANCE(defaultOn = false, section = true),
    SETTINGS_PLAYBACK(defaultOn = false, section = true),
    SETTINGS_CONNECTIONS(defaultOn = true, section = true),

    /** Profiles, PINs and the lock's own settings: never ungated. */
    SETTINGS_PROFILES_AND_LOCK(defaultOn = true, alwaysOn = true, section = true),

    /** Asking Seerr for a title. */
    SEERR_REQUEST(defaultOn = false),

    /** Approving or declining Seerr requests. */
    SEERR_MANAGE(defaultOn = true),

    /** Media Manager: Sonarr/Radarr queues and the download clients. */
    MEDIA_MANAGER(defaultOn = true),

    /** Fork: the standalone Sonarr/Radarr release calendar, private only when a household opts in. */
    CALENDAR(defaultOn = false),

    /** Deleting media from a server, and removing downloads. */
    DELETE_MEDIA(defaultOn = true),
}

/**
 * Fork: the device's app lock. [lockedKeys] are the libraries marked "Requires PIN" (global keys `serverId:libraryId`).
 * The PIN is [ownerProfileId]'s own (a Plex Home admin's Plex PIN, a local profile's PIN) or, with [appPin], an app PIN
 * whose hash is in the secret store; neither means the lock isn't set up and nothing is gated. [idleMinutes] relocks
 * after that long without input (0: never; leaving the foreground always relocks). [gates] holds the user's choices
 * over [LockGate.defaultOn].
 *
 * A client-side convenience: the real enforcement is a Plex managed user's library restrictions on the server.
 */
data class LibraryLockConfig(
    val lockedKeys: Set<String> = emptySet(),
    val ownerProfileId: String? = null,
    val appPin: Boolean = false,
    val idleMinutes: Int = 0,
    val gates: Map<LockGate, Boolean> = emptyMap(),
) {
    val isSetUp: Boolean get() = ownerProfileId != null || appPin

    fun gateOn(gate: LockGate): Boolean = gate.alwaysOn || (gates[gate] ?: gate.defaultOn)
}

/** Where [LibraryLockStore] keeps its config (device-wide, never per profile) and the app PIN's hash (secret store). */
interface LibraryLockStorage {
    suspend fun load(): LibraryLockConfig

    suspend fun save(config: LibraryLockConfig)

    suspend fun appPinHash(): String?

    suspend fun setAppPinHash(hash: String?)

    suspend fun attempts(): PinAttempts

    suspend fun setAttempts(attempts: PinAttempts)
}

/** Persisted, device-wide state for PIN failures. */
data class PinAttempts(val failures: Int = 0, val lockedUntilMillis: Long = 0)

/** Pure PIN lockout policy. Callers persist [snapshot] after a state-changing operation. */
class PinAttemptGuard(initial: PinAttempts = PinAttempts()) {
    private var attempts = initial.takeIf { it.failures >= 0 && it.lockedUntilMillis >= 0 } ?: PinAttempts()

    fun snapshot(): PinAttempts = attempts

    /** Also fixes a clock rollback that would otherwise leave the device locked for longer than the policy permits. */
    fun remainingMillis(now: Long): Long {
        val remaining = attempts.lockedUntilMillis - now
        if (remaining <= 0) return 0
        if (remaining > MAX_LOCKOUT_MILLIS) {
            attempts = attempts.copy(lockedUntilMillis = now + MAX_LOCKOUT_MILLIS)
            return MAX_LOCKOUT_MILLIS
        }
        return remaining
    }

    /** Records one checked, wrong PIN. Calls during an active lockout deliberately do nothing. */
    fun recordFailure(now: Long): PinAttempts {
        if (remainingMillis(now) > 0) return attempts
        val failures = if (attempts.failures == Int.MAX_VALUE) Int.MAX_VALUE else attempts.failures + 1
        attempts = attempts.copy(failures = failures, lockedUntilMillis = lockoutMillis(failures)?.let(now::plus) ?: 0)
        return attempts
    }

    fun reset(): PinAttempts = PinAttempts().also { attempts = it }

    companion object {
        const val MAX_LOCKOUT_MILLIS = 15 * 60_000L
        private const val FIRST_LOCKOUT_MILLIS = 30_000L

        fun lockoutMillis(failures: Int): Long? = when {
            failures < 5 -> null
            failures >= 10 -> MAX_LOCKOUT_MILLIS
            else -> FIRST_LOCKOUT_MILLIS shl (failures - 5)
        }
    }
}

/** Which PIN a profile unlocks with. */
enum class LibraryLockEligibility {
    /** Its own PIN: a Plex Home admin with a Plex PIN, or a local profile with a PIN. */
    PROFILE_PIN,

    /** An admin-capable profile without a PIN: the app PIN. */
    APP_PIN,

    /** A Plex Home user that isn't the Home's admin: it never unlocks, whatever PIN it knows. */
    NOT_ADMIN,

    NO_PROFILE,
}

/**
 * Which PIN [profile] unlocks with. Admin-ness comes from the profile itself, never from the server's owner/admin flag: a
 * Home user signed in on the owner's account can look like the server's owner.
 */
fun libraryLockEligibility(profile: Profile?): LibraryLockEligibility = when (profile) {
    null -> LibraryLockEligibility.NO_PROFILE
    is PlexHomeProfile -> when {
        !profile.plexAdmin -> LibraryLockEligibility.NOT_ADMIN
        profile.plexProtected -> LibraryLockEligibility.PROFILE_PIN
        else -> LibraryLockEligibility.APP_PIN
    }
    is LocalProfile -> if (profile.isPinProtected) LibraryLockEligibility.PROFILE_PIN else LibraryLockEligibility.APP_PIN
}

/** The outcome of asking for a profile's PIN. */
enum class LockPinResult {
    VERIFIED,
    CANCELLED,

    /** The PIN couldn't be checked (no network for plex.tv, no account): it stays locked. */
    FAILED,
}

/** What an unlock or set-up did. */
enum class LibraryUnlockResult {
    UNLOCKED,
    CANCELLED,
    FAILED,

    /** The lock uses another profile's PIN. */
    NOT_OWNER,

    /** The active profile never unlocks (a non-admin Plex Home user, or none). */
    NOT_ELIGIBLE,

    /** There is no lock to open: set it up first. */
    NOT_SET_UP,
}

/** Fork: non-interactive unlock result for a paired remote; it never asks the TV for a PIN. */
sealed class RemoteUnlockResult {
    data object Unlocked : RemoteUnlockResult()
    data class Incorrect(val attemptsLeft: Int?) : RemoteUnlockResult()
    data class LockedOut(val retryAfterSeconds: Long) : RemoteUnlockResult()
    data object NotOwner : RemoteUnlockResult()
    data object NotSetUp : RemoteUnlockResult()
    data object NotEligible : RemoteUnlockResult()
}

/** The PIN dialogs the lock asks through: the profile PIN pad. */
interface LockPinPad {
    /** Asks for and checks [profile]'s own PIN. */
    suspend fun checkProfilePin(profile: Profile): LockPinResult

    /**
     * Gives a profile PIN implementation a guarded prompt. The default preserves simpler implementations, while the
     * production implementation uses it to wrap ProfileServices' internal retry loop.
     */
    suspend fun checkProfilePin(
        profile: Profile,
        prompt: suspend (incorrect: Boolean, ask: suspend (error: String?) -> String?) -> String?,
    ): LockPinResult = checkProfilePin(profile)

    /** Asks for the app PIN; [incorrect]: the last one was wrong. Null when cancelled. */
    suspend fun askAppPin(incorrect: Boolean): String?

    /** A custom error is used for the lockout countdown; the default keeps existing PIN pads source-compatible. */
    suspend fun askAppPin(error: String?): String? = askAppPin(error != null)

    /** Asks for a new app PIN, typed twice; null when cancelled or the two differ. */
    suspend fun askNewAppPin(): String?
}

data class LibraryLockState(
    val config: LibraryLockConfig = LibraryLockConfig(),
    val activeProfileId: String? = null,
    /** The profile that unlocked in this run of the app; null while locked. Never persisted. */
    val unlockedBy: String? = null,
    val eligibility: LibraryLockEligibility = LibraryLockEligibility.NO_PROFILE,
    /** The owner profile no longer exists on this device: a Plex Home admin with a PIN may take the lock over. */
    val ownerMissing: Boolean = false,
    val isInitialized: Boolean = false,
) {
    /** Open for the active profile. A non-admin Plex Home profile is never unlocked. */
    val unlocked: Boolean
        get() = config.isSetUp && unlockedBy != null && unlockedBy == activeProfileId && eligibility != LibraryLockEligibility.NOT_ADMIN

    /** Set up and not open: gated features are closed. */
    val isLocked: Boolean get() = config.isSetUp && !unlocked

    /** The "Requires PIN" libraries out of sight now: only while the lock is on and closed. */
    val lockedOutKeys: Set<String> get() = if (isLocked) config.lockedKeys else emptySet()

    /** Whether [gate] keeps its feature closed now. */
    fun blocks(gate: LockGate): Boolean = isLocked && config.gateOn(gate)

    /** Whether a Settings page in [section] (null: no section of its own) is closed now. */
    fun blocksSettings(section: LockGate?): Boolean = blocks(LockGate.SETTINGS) || (section != null && blocks(section))

    /** The lock's own settings may change: only while open. */
    val canManage: Boolean get() = unlocked
}

/** Fork: the relock-after-idle choices Settings offers, in minutes; 0 is "only when the app closes". */
val LOCK_IDLE_CHOICES = listOf(0, 5, 15, 30, 60)

/**
 * Fork: the device's app lock and whether it's open. Locked, the "Requires PIN" libraries are out of sight (sidebar,
 * Home rows, Continue Watching, search, voice) and the gated features ([LockGate]) closed, for every profile. The PIN
 * is the set-up profile's own when it has one, else an app PIN. One profile, no switching: the lock icon opens and
 * closes it. It closes again when the app leaves the foreground, after [LibraryLockConfig.idleMinutes] without input,
 * and on any change of profile.
 */
class LibraryLockStore(
    private val storage: LibraryLockStorage,
    private val activeProfile: StateFlow<Profile?>,
    private val profiles: StateFlow<List<Profile>>,
    private val pins: LockPinPad,
    private val foreground: StateFlow<Boolean>,
    private val nowMillis: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    private val scope: CoroutineScope,
) {
    private val config = MutableStateFlow<LibraryLockConfig?>(null)
    private val unlockedBy = MutableStateFlow<String?>(null)
    private var lastActivity = 0L
    private var idleJob: Job? = null
    private val writes = Mutex()
    private val attemptWrites = Mutex()
    private lateinit var attemptGuard: PinAttemptGuard

    val state: StateFlow<LibraryLockState> = combine(config, activeProfile, profiles, unlockedBy) { cfg, active, all, by ->
        snapshotOf(cfg, active, all, by)
    }.stateIn(scope, SharingStarted.Eagerly, LibraryLockState())

    /** Changes of the libraries out of sight; read the value itself with [snapshot], which is never stale. */
    val lockedOutKeys: StateFlow<Set<String>> = state.map { it.lockedOutKeys }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** The state as of now, read straight from its sources (the flows above trail them by a dispatch). */
    fun snapshot(): LibraryLockState = snapshotOf(config.value, activeProfile.value, profiles.value, unlockedBy.value)

    private fun snapshotOf(cfg: LibraryLockConfig?, active: Profile?, all: List<Profile>, by: String?): LibraryLockState {
        val owner = cfg?.ownerProfileId
        return LibraryLockState(
            config = cfg ?: LibraryLockConfig(),
            activeProfileId = active?.id,
            unlockedBy = by,
            eligibility = libraryLockEligibility(active),
            ownerMissing = owner != null && all.isNotEmpty() && all.none { it.id == owner },
            isInitialized = cfg != null,
        )
    }

    private val initJob = scope.launch {
        config.value = storage.load()
        attemptGuard = PinAttemptGuard(storage.attempts())
    }

    init {
        // Any change of profile closes the lock: an unlock never carries over to another profile.
        scope.launch { activeProfile.map { it?.id }.distinctUntilChanged().drop(1).collect { relock() } }
        // Leaving the foreground always closes it.
        scope.launch { foreground.drop(1).collect { fg -> if (!fg) relock() } }
    }

    suspend fun ensureInitialized() = initJob.join()

    /** Fork: remaining persisted PIN lockout, rounded up for a remote status response. */
    suspend fun lockoutSeconds(): Long = ((remainingLockoutMillis() + 999) / 1_000)

    /** Whether [gate] keeps its feature closed now. */
    fun blocks(gate: LockGate): Boolean = snapshot().blocks(gate)

    /** Lets a gated action through: at once while [gate] is open, else after an unlock with the PIN. Whether it may. */
    suspend fun authorize(gate: LockGate): Boolean {
        ensureInitialized()
        if (!snapshot().blocks(gate)) return true
        return unlock() == LibraryUnlockResult.UNLOCKED && !snapshot().blocks(gate)
    }

    /**
     * Sets the lock up for the active profile: with its own PIN when it has one (checked now), else with a new app PIN
     * typed twice. It is open afterwards. Already set up, this is [unlock].
     */
    suspend fun setUp(): LibraryUnlockResult {
        ensureInitialized()
        val profile = activeProfile.value ?: return LibraryUnlockResult.NOT_ELIGIBLE
        if (snapshot().config.isSetUp) return unlock()
        return when (libraryLockEligibility(profile)) {
            LibraryLockEligibility.PROFILE_PIN -> when (checkProfilePin(profile)) {
                LockPinResult.CANCELLED -> LibraryUnlockResult.CANCELLED
                LockPinResult.FAILED -> LibraryUnlockResult.FAILED
                LockPinResult.VERIFIED -> opened(profile) { update { it.copy(ownerProfileId = profile.id, appPin = false) } }
            }
            LibraryLockEligibility.APP_PIN -> {
                val pin = pins.askNewAppPin() ?: return LibraryUnlockResult.CANCELLED
                opened(profile) {
                    storage.setAppPinHash(computePinHash(pin))
                    update { it.copy(ownerProfileId = null, appPin = true) }
                }
            }
            else -> LibraryUnlockResult.NOT_ELIGIBLE
        }
    }

    /**
     * Opens the lock with its PIN: the owner profile's own (a missing owner is taken over by a Plex Home admin with a
     * PIN), or the app PIN. A non-admin Plex Home profile never unlocks and is never asked.
     */
    suspend fun unlock(): LibraryUnlockResult {
        ensureInitialized()
        val profile = activeProfile.value ?: return LibraryUnlockResult.NOT_ELIGIBLE
        val current = snapshot()
        if (!current.config.isSetUp) return LibraryUnlockResult.NOT_SET_UP
        val eligibility = libraryLockEligibility(profile)
        if (eligibility == LibraryLockEligibility.NOT_ADMIN || eligibility == LibraryLockEligibility.NO_PROFILE) return LibraryUnlockResult.NOT_ELIGIBLE
        if (current.unlocked) return LibraryUnlockResult.UNLOCKED
        val owner = current.config.ownerProfileId
        if (owner != null) {
            val takeover = owner != profile.id && current.ownerMissing && profile is PlexHomeProfile &&
                eligibility == LibraryLockEligibility.PROFILE_PIN
            if (owner != profile.id && !takeover) return LibraryUnlockResult.NOT_OWNER
            return when (checkProfilePin(profile)) {
                LockPinResult.CANCELLED -> LibraryUnlockResult.CANCELLED
                LockPinResult.FAILED -> LibraryUnlockResult.FAILED
                LockPinResult.VERIFIED -> opened(profile) { if (takeover) update { it.copy(ownerProfileId = profile.id) } }
            }
        }
        // The app PIN. A hash gone missing (a data reset) can't be checked: it stays locked.
        val hash = storage.appPinHash() ?: return LibraryUnlockResult.FAILED
        var incorrect = false
        while (true) {
            if (incorrect) recordPinFailure()
            val pin = askWhileLocked { error -> pins.askAppPin(error ?: if (incorrect) T.profiles.incorrectPinTryAgain else null) }
                ?: return LibraryUnlockResult.CANCELLED
            if (verifyPin(pin, hash)) {
                resetPinAttempts()
                return opened(profile) {}
            }
            incorrect = true
        }
    }

    /**
     * Fork: verifies [pin] once without displaying a prompt. This deliberately uses the same persisted attempt guard as
     * the interactive flow, including profile PIN retries which are reported by [LockPinPad]'s guarded prompt.
     */
    suspend fun unlockWithPin(pin: String): RemoteUnlockResult = remotePinChecks.withLock { unlockWithPinNow(pin) }

    /** Verifies the same credential the TV lock uses without opening the TV lock or changing its attempt counters. */
    suspend fun verifyForWebUi(pin: String): Boolean = remotePinChecks.withLock {
        ensureInitialized()
        val profile = activeProfile.value ?: return@withLock false
        val current = snapshot()
        if (!current.config.isSetUp || libraryLockEligibility(profile) == LibraryLockEligibility.NOT_ADMIN) return@withLock false
        val owner = current.config.ownerProfileId
        if (owner != null) {
            if (owner != profile.id) return@withLock false
            var supplied = false
            return@withLock pins.checkProfilePin(profile) { _, _ -> if (supplied) null else pin.also { supplied = true } } == LockPinResult.VERIFIED
        }
        storage.appPinHash()?.let { verifyPin(pin, it) } ?: false
    }

    /** Fork: one remote PIN check at a time, so parallel guesses can't all pass the lockout check before any failure lands. */
    private val remotePinChecks = Mutex()

    private suspend fun unlockWithPinNow(pin: String): RemoteUnlockResult {
        ensureInitialized()
        val remaining = remainingLockoutMillis()
        if (remaining > 0) return RemoteUnlockResult.LockedOut((remaining + 999) / 1_000)
        val profile = activeProfile.value ?: return RemoteUnlockResult.NotEligible
        val current = snapshot()
        if (!current.config.isSetUp) return RemoteUnlockResult.NotSetUp
        val eligibility = libraryLockEligibility(profile)
        if (eligibility == LibraryLockEligibility.NOT_ADMIN || eligibility == LibraryLockEligibility.NO_PROFILE) {
            return RemoteUnlockResult.NotEligible
        }
        if (current.unlocked) return RemoteUnlockResult.Unlocked
        val owner = current.config.ownerProfileId
        if (owner != null) {
            val takeover = owner != profile.id && current.ownerMissing && profile is PlexHomeProfile &&
                eligibility == LibraryLockEligibility.PROFILE_PIN
            if (owner != profile.id && !takeover) return RemoteUnlockResult.NotOwner
            var supplied = false
            var recordedFailure = false
            val result = pins.checkProfilePin(profile) { incorrect, _ ->
                if (incorrect) {
                    recordPinFailure()
                    recordedFailure = true
                }
                if (supplied) null else {
                    supplied = true
                    pin
                }
            }
            if (result == LockPinResult.VERIFIED) {
                resetPinAttempts()
                return if (opened(profile) { if (takeover) update { it.copy(ownerProfileId = profile.id) } } == LibraryUnlockResult.UNLOCKED) {
                    RemoteUnlockResult.Unlocked
                } else {
                    RemoteUnlockResult.NotEligible
                }
            }
            // Production profile verification asks again after a wrong PIN; that guarded second ask records it.
            // Simpler implementations can return FAILED directly, where a submitted PIN is still an incorrect result.
            if (!recordedFailure) recordPinFailure()
            val after = remainingLockoutMillis()
            return if (after > 0) RemoteUnlockResult.LockedOut((after + 999) / 1_000)
            else RemoteUnlockResult.Incorrect(attemptsLeft())
        }
        val hash = storage.appPinHash() ?: return RemoteUnlockResult.Incorrect(attemptsLeft())
        if (verifyPin(pin, hash)) {
            resetPinAttempts()
            return if (opened(profile) {} == LibraryUnlockResult.UNLOCKED) RemoteUnlockResult.Unlocked else RemoteUnlockResult.NotEligible
        }
        recordPinFailure()
        val after = remainingLockoutMillis()
        return if (after > 0) RemoteUnlockResult.LockedOut((after + 999) / 1_000)
        else RemoteUnlockResult.Incorrect(attemptsLeft())
    }

    /** The lock icon: closes an open lock, else asks the PIN (or sets the lock up). */
    suspend fun toggle(): LibraryUnlockResult {
        ensureInitialized()
        val current = snapshot()
        if (current.unlocked) {
            relock()
            return LibraryUnlockResult.CANCELLED
        }
        return if (current.config.isSetUp) unlock() else setUp()
    }

    /** Closes the lock now. */
    fun relock() {
        idleJob?.cancel()
        idleJob = null
        unlockedBy.value = null
    }

    /** Input happened (a key, a touch, a video playing): the idle relock counts from now. */
    fun noteActivity() {
        lastActivity = nowMillis()
    }

    /** Marks [libraryKey] "Requires PIN" or not; only while open. Whether it changed anything. */
    suspend fun setLocked(libraryKey: String, locked: Boolean): Boolean {
        if (!isOpen()) return false
        var changed = false
        update { cfg ->
            if ((libraryKey in cfg.lockedKeys) == locked) return@update cfg
            changed = true
            cfg.copy(lockedKeys = if (locked) cfg.lockedKeys + libraryKey else cfg.lockedKeys - libraryKey)
        }
        return changed
    }

    /** Turns [gate] on or off; only while open, never an [LockGate.alwaysOn] one. */
    suspend fun setGate(gate: LockGate, on: Boolean): Boolean {
        if (gate.alwaysOn || !isOpen()) return false
        update { it.copy(gates = it.gates + (gate to on)) }
        return true
    }

    /**
     * Fork: settings sync's gate choices, all at once: while the lock is open, or not set up (no PIN protects anything
     * yet, and the choices take effect once one is). Refused while set up and closed; [LockGate.alwaysOn] gates are
     * ignored. A gate [gates] leaves out keeps its choice.
     */
    suspend fun applySyncedGates(gates: Map<LockGate, Boolean>): Boolean {
        ensureInitialized()
        if (snapshot().isLocked) return false
        val allowed = gates.filterKeys { !it.alwaysOn }
        update { it.copy(gates = it.gates + allowed) }
        return true
    }

    /** How long without input before it relocks; only while open. */
    suspend fun setIdleMinutes(minutes: Int): Boolean {
        if (minutes < 0 || !isOpen()) return false
        update { it.copy(idleMinutes = minutes) }
        watchIdle()
        return true
    }

    /** Removes the lock (its libraries, gates and app PIN); only while open. Nothing is gated afterwards. */
    suspend fun turnOff(): Boolean {
        if (!isOpen()) return false
        storage.setAppPinHash(null)
        update { LibraryLockConfig() }
        relock()
        return true
    }

    /** Turns the master switch on (setting up or opening) or off (opening first, then removing the lock). */
    suspend fun setEnabled(on: Boolean): LibraryUnlockResult {
        ensureInitialized()
        if (libraryLockEligibility(activeProfile.value) == LibraryLockEligibility.NOT_ADMIN) return LibraryUnlockResult.NOT_ELIGIBLE
        val current = snapshot()
        if (on) return when {
            !current.config.isSetUp -> setUp()
            current.unlocked -> LibraryUnlockResult.UNLOCKED
            else -> unlock()
        }
        if (!current.config.isSetUp) return LibraryUnlockResult.UNLOCKED
        if (!current.unlocked) {
            val result = unlock()
            if (result != LibraryUnlockResult.UNLOCKED) return result
        }
        turnOff()
        return LibraryUnlockResult.UNLOCKED
    }

    /** Replaces the open lock's credential with a newly entered app PIN. */
    suspend fun changePin(): LibraryUnlockResult {
        if (!isOpen()) return if (snapshot().config.isSetUp) LibraryUnlockResult.CANCELLED else LibraryUnlockResult.NOT_SET_UP
        val pin = pins.askNewAppPin() ?: return LibraryUnlockResult.CANCELLED
        // The dialog may have outlived the unlock (idle, background, a profile switch).
        if (!isOpen()) return LibraryUnlockResult.CANCELLED
        storage.setAppPinHash(computePinHash(pin))
        update { it.copy(ownerProfileId = null, appPin = true) }
        return LibraryUnlockResult.UNLOCKED
    }

    /** Replaces the open app PIN with the active profile's verified PIN. */
    suspend fun useProfilePin(): LibraryUnlockResult {
        if (!isOpen()) return if (snapshot().config.isSetUp) LibraryUnlockResult.CANCELLED else LibraryUnlockResult.NOT_SET_UP
        val profile = activeProfile.value ?: return LibraryUnlockResult.NOT_ELIGIBLE
        if (libraryLockEligibility(profile) != LibraryLockEligibility.PROFILE_PIN) return LibraryUnlockResult.NOT_ELIGIBLE
        return when (checkProfilePin(profile)) {
            LockPinResult.CANCELLED -> LibraryUnlockResult.CANCELLED
            LockPinResult.FAILED -> LibraryUnlockResult.FAILED
            LockPinResult.VERIFIED -> {
                if (!isOpen() || activeProfile.value?.id != profile.id) return LibraryUnlockResult.CANCELLED
                update { it.copy(ownerProfileId = profile.id, appPin = false) }
                storage.setAppPinHash(null)
                LibraryUnlockResult.UNLOCKED
            }
        }
    }

    private suspend fun isOpen(): Boolean {
        ensureInitialized()
        return snapshot().unlocked
    }

    private suspend fun opened(profile: Profile, before: suspend () -> Unit): LibraryUnlockResult {
        // The PIN dialog may have outlived a profile switch.
        if (activeProfile.value?.id != profile.id) return LibraryUnlockResult.CANCELLED
        before()
        unlockedBy.value = profile.id
        lastActivity = nowMillis()
        watchIdle()
        return LibraryUnlockResult.UNLOCKED
    }

    private suspend fun checkProfilePin(profile: Profile): LockPinResult = ensureInitialized().let { _ -> pins.checkProfilePin(profile) { incorrect, ask ->
        if (incorrect) recordPinFailure()
        askWhileLocked { error -> ask(error ?: if (incorrect) T.profiles.incorrectPinTryAgain else null) }
    }.also { result -> if (result == LockPinResult.VERIFIED) resetPinAttempts() } }

    /** Keeps the dialog open during a lockout, discarding every submitted PIN until the clock reaches its deadline. */
    private suspend fun askWhileLocked(ask: suspend (error: String?) -> String?): String? {
        while (true) {
            val remaining = remainingLockoutMillis()
            if (remaining <= 0) return ask(null)
            ask(T.libraries.locks.tooManyWrongPins(formatLockout(remaining))) ?: return null
        }
    }

    private suspend fun remainingLockoutMillis(): Long = attemptWrites.withLock {
        val before = attemptGuard.snapshot()
        val remaining = attemptGuard.remainingMillis(nowMillis())
        if (attemptGuard.snapshot() != before) storage.setAttempts(attemptGuard.snapshot())
        remaining
    }

    private suspend fun recordPinFailure() = attemptWrites.withLock {
        attemptGuard.recordFailure(nowMillis())
        storage.setAttempts(attemptGuard.snapshot())
    }

    private suspend fun resetPinAttempts() = attemptWrites.withLock {
        if (attemptGuard.snapshot() != PinAttempts()) storage.setAttempts(attemptGuard.reset())
    }

    /** Attempts before the first lockout, when the counter is usable and the lock isn't currently timed. */
    private suspend fun attemptsLeft(): Int? = attemptWrites.withLock {
        (5 - attemptGuard.snapshot().failures).coerceAtLeast(0)
    }

    private fun formatLockout(remainingMillis: Long): String {
        val seconds = (remainingMillis + 999) / 1_000
        return if (seconds < 60) "$seconds s" else "${seconds / 60} m ${seconds % 60} s"
    }

    private suspend fun update(change: (LibraryLockConfig) -> LibraryLockConfig) = writes.withLock {
        val before = config.value ?: storage.load()
        val after = change(before)
        if (after == before) return@withLock
        storage.save(after)
        config.value = after
    }

    private fun watchIdle() {
        idleJob?.cancel()
        val limit = (config.value?.idleMinutes ?: 0) * 60_000L
        if (limit <= 0 || unlockedBy.value == null) return
        idleJob = scope.launch {
            while (true) {
                val left = limit - (nowMillis() - lastActivity)
                if (left <= 0) {
                    unlockedBy.value = null
                    return@launch
                }
                delay(left)
            }
        }
    }
}

/**
 * Fork: [LibraryLockStorage] in the device settings ([com.edde746.plezy.settings.AppSettings.libraryLocks] and kin) and
 * the secret store (the app PIN's hash).
 */
class DeviceLibraryLockStorage(
    private val settings: com.edde746.plezy.data.settings.DeviceSettingsRepository,
    private val secrets: com.edde746.plezy.secrets.SecretStore,
) : LibraryLockStorage {
    override suspend fun load(): LibraryLockConfig {
        val gates = settings.value(com.edde746.plezy.settings.AppSettings.libraryLockGates).mapNotNull { entry ->
            val parts = entry.split('=', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val gate = LockGate.entries.firstOrNull { it.name == parts[0] } ?: return@mapNotNull null
            gate to (parts[1] == "on")
        }.toMap()
        return LibraryLockConfig(
            lockedKeys = settings.value(com.edde746.plezy.settings.AppSettings.libraryLocks).toSet(),
            ownerProfileId = settings.value(com.edde746.plezy.settings.AppSettings.libraryLockOwner),
            appPin = settings.value(com.edde746.plezy.settings.AppSettings.libraryLockAppPin),
            idleMinutes = settings.value(com.edde746.plezy.settings.AppSettings.libraryLockIdleMinutes),
            gates = gates,
        )
    }

    override suspend fun save(config: LibraryLockConfig) {
        settings.set(com.edde746.plezy.settings.AppSettings.libraryLockOwner, config.ownerProfileId)
        settings.set(com.edde746.plezy.settings.AppSettings.libraryLockAppPin, config.appPin)
        settings.set(com.edde746.plezy.settings.AppSettings.libraryLockIdleMinutes, config.idleMinutes)
        settings.set(
            com.edde746.plezy.settings.AppSettings.libraryLockGates,
            config.gates.map { (gate, on) -> "${gate.name}=${if (on) "on" else "off"}" }.sorted(),
        )
        settings.set(com.edde746.plezy.settings.AppSettings.libraryLocks, config.lockedKeys.sorted())
    }

    override suspend fun appPinHash(): String? = secrets.get(APP_PIN_KEY)?.decodeToString()?.takeIf { it.isNotEmpty() }

    override suspend fun setAppPinHash(hash: String?) {
        if (hash == null) secrets.delete(APP_PIN_KEY) else secrets.put(APP_PIN_KEY, hash.encodeToByteArray())
    }

    override suspend fun attempts(): PinAttempts = secrets.get(ATTEMPTS_KEY)?.decodeToString()?.let { encoded ->
        val parts = encoded.split(':', limit = 2)
        val failures = parts.getOrNull(0)?.toIntOrNull()
        val until = parts.getOrNull(1)?.toLongOrNull()
        if (failures == null || failures < 0 || until == null || until < 0) PinAttempts() else PinAttempts(failures, until)
    } ?: PinAttempts()

    override suspend fun setAttempts(attempts: PinAttempts) {
        secrets.put(ATTEMPTS_KEY, "${attempts.failures}:${attempts.lockedUntilMillis}".encodeToByteArray())
    }

    private companion object {
        const val APP_PIN_KEY = "app_lock.pin_hash"
        const val ATTEMPTS_KEY = "app_lock.pin_attempts"
    }
}
