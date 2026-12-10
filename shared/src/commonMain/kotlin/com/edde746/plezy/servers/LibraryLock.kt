package com.edde746.plezy.servers

import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.PlexHomeProfile
import com.edde746.plezy.profiles.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fork: the device's library locks. [lockedKeys] are library global keys (`serverId:libraryId`); [ownerProfileId] is
 * the profile that set them up, the only one whose PIN unlocks them; [relockMinutes] is how long an unlock lasts, 0 for
 * "until the app leaves the foreground".
 *
 * A client-side convenience: the real enforcement is a Plex managed user's library restrictions on the server.
 */
data class LibraryLockConfig(
    val lockedKeys: Set<String> = emptySet(),
    val ownerProfileId: String? = null,
    val relockMinutes: Int = 0,
)

/** Where [LibraryLockStore] keeps its [LibraryLockConfig]: device-wide, never per profile. */
interface LibraryLockStorage {
    suspend fun load(): LibraryLockConfig

    suspend fun save(config: LibraryLockConfig)
}

/** Whether a profile may own (set up and unlock) library locks. */
enum class LibraryLockEligibility {
    ELIGIBLE,

    /** An admin-capable profile without a PIN: it has to get one first. */
    NEEDS_PIN,

    /** A Plex Home user that isn't the Home's admin: never. */
    NOT_ADMIN,

    NO_PROFILE,
}

/**
 * Whether [profile] may own library locks: a Plex Home profile only as the Home's admin with a Plex PIN, a local profile
 * only with its own PIN. Admin-ness comes from the profile itself, never from the server's owner/admin flag: a Home
 * user signed in on the owner's account can look like the server's owner.
 */
fun libraryLockEligibility(profile: Profile?): LibraryLockEligibility = when (profile) {
    null -> LibraryLockEligibility.NO_PROFILE
    is PlexHomeProfile -> when {
        !profile.plexAdmin -> LibraryLockEligibility.NOT_ADMIN
        !profile.plexProtected -> LibraryLockEligibility.NEEDS_PIN
        else -> LibraryLockEligibility.ELIGIBLE
    }
    is LocalProfile -> if (profile.isPinProtected) LibraryLockEligibility.ELIGIBLE else LibraryLockEligibility.NEEDS_PIN
}

/**
 * The locked libraries [activeProfileId] can't see: all of [config]'s locked ones, unless that profile is the owner and
 * is the one that unlocked them ([unlockedBy]). Any other profile, a kid's included, always gets the full set.
 */
fun lockedOutLibraryKeys(config: LibraryLockConfig, activeProfileId: String?, unlockedBy: String?): Set<String> {
    val owner = config.ownerProfileId
    val open = owner != null && activeProfileId != null && unlockedBy == activeProfileId && owner == activeProfileId
    return if (open) emptySet() else config.lockedKeys
}

/** The outcome of asking for the unlock PIN. */
enum class LockPinResult {
    VERIFIED,
    CANCELLED,

    /** The PIN couldn't be checked (no network for plex.tv, no account): the libraries stay locked. */
    FAILED,
}

/** What [LibraryLockStore.unlock] did. */
enum class LibraryUnlockResult {
    UNLOCKED,
    CANCELLED,
    FAILED,

    /** The active profile isn't the locks' owner: only the owner's PIN unlocks. */
    NOT_OWNER,

    /** The active profile can't own locks ([LibraryLockEligibility]). */
    NOT_ELIGIBLE,
}

data class LibraryLockState(
    val config: LibraryLockConfig = LibraryLockConfig(),
    val activeProfileId: String? = null,
    /** The profile whose PIN opened the locks in this run of the app; null while locked. Never persisted. */
    val unlockedBy: String? = null,
    val eligibility: LibraryLockEligibility = LibraryLockEligibility.NO_PROFILE,
    /** The owner profile no longer exists on this device: an eligible Plex Home admin may take the locks over. */
    val ownerMissing: Boolean = false,
    val isInitialized: Boolean = false,
) {
    /** The locked libraries out of sight now. Until the config is read that's unknown: callers wait ([LibraryLockStore.ensureInitialized]). */
    val lockedOutKeys: Set<String> get() = lockedOutLibraryKeys(config, activeProfileId, unlockedBy)

    /** The locks are open for the active profile, so it may change them (lock, unlock, relock timing). */
    val canManage: Boolean
        get() = unlockedBy != null && unlockedBy == activeProfileId &&
            (config.ownerProfileId == null || config.ownerProfileId == unlockedBy)

    val hasLocks: Boolean get() = config.lockedKeys.isNotEmpty()

    /** The active profile is the owner (or, with no owner yet, could become one). */
    val isOwner: Boolean
        get() = activeProfileId != null && (config.ownerProfileId == activeProfileId || (config.ownerProfileId == null && eligibility == LibraryLockEligibility.ELIGIBLE))
}

/**
 * Fork: the device's library locks and whether they're open. A locked library is out of sight (sidebar, Home rows,
 * Continue Watching, search, voice) for every profile, until its owner enters their own PIN; then for the owner only.
 * The unlock ends when the active profile changes, when the app leaves the foreground (relock "when the app closes"),
 * or after [LibraryLockConfig.relockMinutes].
 *
 * [verifyPin] asks for and checks a profile's PIN through the profile PIN pad: plex.tv for a Plex Home admin, the
 * stored hash for a local profile. No new secret is stored.
 */
class LibraryLockStore(
    private val storage: LibraryLockStorage,
    private val activeProfile: StateFlow<Profile?>,
    private val profiles: StateFlow<List<Profile>>,
    private val verifyPin: suspend (Profile) -> LockPinResult,
    private val foreground: StateFlow<Boolean>,
    private val nowMillis: () -> Long,
    private val scope: CoroutineScope,
) {
    private val config = MutableStateFlow<LibraryLockConfig?>(null)
    private val unlockedBy = MutableStateFlow<String?>(null)
    private var unlockedAt = 0L
    private var relockJob: Job? = null
    private val writes = Mutex()

    val state: StateFlow<LibraryLockState> = combine(config, activeProfile, profiles, unlockedBy) { cfg, active, all, by ->
        snapshotOf(cfg, active, all, by)
    }.stateIn(scope, SharingStarted.Eagerly, LibraryLockState())

    /** Changes of the locked libraries out of sight; read the value itself with [snapshot], which is never stale. */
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

    private val initJob = scope.launch { config.value = storage.load() }

    init {
        // Any change of profile closes the locks: a parent's unlock never carries over to a kid's profile.
        scope.launch { activeProfile.map { it?.id }.distinctUntilChanged().drop(1).collect { relock() } }
        scope.launch {
            foreground.drop(1).collect { fg ->
                val minutes = config.value?.relockMinutes ?: 0
                if (!fg && minutes <= 0) relock()
                if (fg && minutes > 0 && unlockedBy.value != null && nowMillis() - unlockedAt >= minutes * 60_000L) relock()
            }
        }
    }

    suspend fun ensureInitialized() = initJob.join()

    /**
     * Asks the active profile's PIN and opens the locks for it. Only the owner can; with no owner yet any eligible profile
     * can (and becomes the owner on its first lock); with the owner gone from the device, an eligible Plex Home admin
     * takes the locks over.
     */
    suspend fun unlock(): LibraryUnlockResult {
        ensureInitialized()
        val profile = activeProfile.value ?: return LibraryUnlockResult.NOT_ELIGIBLE
        if (libraryLockEligibility(profile) != LibraryLockEligibility.ELIGIBLE) return LibraryUnlockResult.NOT_ELIGIBLE
        val current = snapshot()
        val owner = current.config.ownerProfileId
        val takeover = owner != null && owner != profile.id && current.ownerMissing && profile is PlexHomeProfile
        if (owner != null && owner != profile.id && !takeover) return LibraryUnlockResult.NOT_OWNER
        return when (verifyPin(profile)) {
            LockPinResult.CANCELLED -> LibraryUnlockResult.CANCELLED
            LockPinResult.FAILED -> LibraryUnlockResult.FAILED
            LockPinResult.VERIFIED -> {
                // The PIN dialog may have outlived a profile switch.
                if (activeProfile.value?.id != profile.id) return LibraryUnlockResult.CANCELLED
                if (takeover) update { it.copy(ownerProfileId = profile.id) }
                unlockedBy.value = profile.id
                unlockedAt = nowMillis()
                scheduleRelock()
                LibraryUnlockResult.UNLOCKED
            }
        }
    }

    /** Closes the locks now. */
    fun relock() {
        relockJob?.cancel()
        relockJob = null
        unlockedBy.value = null
    }

    /** Locks or unlocks [libraryKey]; only while [LibraryLockState.canManage]. Whether it changed anything. */
    suspend fun setLocked(libraryKey: String, locked: Boolean): Boolean {
        ensureInitialized()
        if (!snapshot().canManage) return false
        val by = unlockedBy.value ?: return false
        var changed = false
        update { cfg ->
            if ((libraryKey in cfg.lockedKeys) == locked) return@update cfg
            changed = true
            val keys = if (locked) cfg.lockedKeys + libraryKey else cfg.lockedKeys - libraryKey
            // The first lock makes its profile the owner; the last one gone frees the locks for anyone eligible.
            cfg.copy(lockedKeys = keys, ownerProfileId = if (keys.isEmpty()) null else cfg.ownerProfileId ?: by)
        }
        return changed
    }

    /** How long an unlock lasts; only while [LibraryLockState.canManage]. */
    suspend fun setRelockMinutes(minutes: Int): Boolean {
        ensureInitialized()
        if (!snapshot().canManage || minutes < 0) return false
        update { it.copy(relockMinutes = minutes) }
        scheduleRelock()
        return true
    }

    private suspend fun update(change: (LibraryLockConfig) -> LibraryLockConfig) = writes.withLock {
        val before = config.value ?: storage.load()
        val after = change(before)
        if (after == before) return@withLock
        storage.save(after)
        config.value = after
    }

    private fun scheduleRelock() {
        relockJob?.cancel()
        val minutes = config.value?.relockMinutes ?: 0
        if (minutes <= 0 || unlockedBy.value == null) return
        val remaining = minutes * 60_000L - (nowMillis() - unlockedAt)
        relockJob = scope.launch {
            delay(remaining.coerceAtLeast(0))
            unlockedBy.value = null
        }
    }

    companion object {
        /** The relock choices Settings offers, in minutes; 0 is "when the app closes". */
        val RELOCK_CHOICES = listOf(0, 15, 60, 240)
    }
}

/** Fork: [LibraryLockStorage] in the device settings ([com.edde746.plezy.settings.AppSettings.libraryLocks] and kin). */
class DeviceLibraryLockStorage(private val settings: com.edde746.plezy.data.settings.DeviceSettingsRepository) : LibraryLockStorage {
    override suspend fun load(): LibraryLockConfig = LibraryLockConfig(
        lockedKeys = settings.value(com.edde746.plezy.settings.AppSettings.libraryLocks).toSet(),
        ownerProfileId = settings.value(com.edde746.plezy.settings.AppSettings.libraryLockOwner),
        relockMinutes = settings.value(com.edde746.plezy.settings.AppSettings.libraryLockRelockMinutes),
    )

    override suspend fun save(config: LibraryLockConfig) {
        settings.set(com.edde746.plezy.settings.AppSettings.libraryLockOwner, config.ownerProfileId)
        settings.set(com.edde746.plezy.settings.AppSettings.libraryLockRelockMinutes, config.relockMinutes)
        settings.set(com.edde746.plezy.settings.AppSettings.libraryLocks, config.lockedKeys.sorted())
    }
}
