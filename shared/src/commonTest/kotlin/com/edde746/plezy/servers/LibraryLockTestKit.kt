package com.edde746.plezy.servers

import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.PlexHomeProfile
import com.edde746.plezy.profiles.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

class FakeLibraryLockStorage(var config: LibraryLockConfig = LibraryLockConfig(), var pinHash: String? = null) : LibraryLockStorage {
    var saves = 0
    var pinAttempts = PinAttempts()

    override suspend fun appPinHash(): String? = pinHash

    override suspend fun setAppPinHash(hash: String?) {
        pinHash = hash
    }

    override suspend fun load(): LibraryLockConfig = config

    override suspend fun save(config: LibraryLockConfig) {
        saves++
        this.config = config
    }

    override suspend fun attempts(): PinAttempts = pinAttempts

    override suspend fun setAttempts(attempts: PinAttempts) {
        pinAttempts = attempts
    }
}

/** The Plex Home admin, with a Plex PIN: who sets up the locks. */
val parentProfile = PlexHomeProfile(
    id = "plex-home-acct-1-aaaaaaaaaaaaaaaa",
    displayName = "Tim",
    parentConnectionId = "acct-1",
    plexHomeUserUuid = "aaaaaaaaaaaaaaaa",
    plexAdmin = true,
    plexProtected = true,
)

/**
 * A kid's Plex Home user on the same account, with a PIN of their own. Not the admin: on a server the account owns, the
 * server still reports owner/admin for its token, which must not matter.
 */
val kidProfile = PlexHomeProfile(
    id = "plex-home-acct-1-bbbbbbbbbbbbbbbb",
    displayName = "Kid",
    parentConnectionId = "acct-1",
    plexHomeUserUuid = "bbbbbbbbbbbbbbbb",
    plexAdmin = false,
    plexRestricted = false,
    plexProtected = true,
)

/** A local profile without a PIN. */
val openLocalProfile = LocalProfile(id = "local-open", displayName = "Guest", createdAt = 0)

/**
 * A [LibraryLockStore] over fakes: [active] profile, [foreground], a clock in [now], and a PIN pad. The profile PIN check
 * answers [pinAnswer] and records whose PIN was asked for in [pinAskedFor]; the app PIN pad answers [appPins] in turn
 * (null: cancel) and records each ask's "incorrect" flag in [appPinAsks]; a new app PIN is [newAppPin].
 */
class LockHarness(
    scope: CoroutineScope,
    config: LibraryLockConfig = LibraryLockConfig(),
    activeProfile: Profile? = parentProfile,
    allProfiles: List<Profile> = listOf(parentProfile, kidProfile),
    appPinHash: String? = null,
) {
    val storage = FakeLibraryLockStorage(config, appPinHash)
    val active = MutableStateFlow(activeProfile)
    val profiles = MutableStateFlow(allProfiles)
    val foreground = MutableStateFlow(true)
    var now = 0L

    /** The store's clock; [now] unless a test points it at the scheduler's virtual time. */
    var clock: () -> Long = { now }
    var pinAnswer = LockPinResult.VERIFIED
    val pinAskedFor = mutableListOf<String>()
    val appPins = ArrayDeque<String?>()
    val appPinAsks = mutableListOf<Boolean>()
    val appPinErrors = mutableListOf<String?>()
    val profilePins = ArrayDeque<String?>()
    val profilePinErrors = mutableListOf<String?>()
    var newAppPin: String? = null
    var onProfilePin: () -> Unit = {}
    var onNewAppPin: () -> Unit = {}

    val pins = object : LockPinPad {
        override suspend fun checkProfilePin(profile: Profile): LockPinResult {
            pinAskedFor += profile.id
            onProfilePin()
            return pinAnswer
        }

        override suspend fun checkProfilePin(
            profile: Profile,
            prompt: suspend (incorrect: Boolean, ask: suspend (error: String?) -> String?) -> String?,
        ): LockPinResult {
            if (profilePins.isEmpty()) return checkProfilePin(profile)
            pinAskedFor += profile.id
            var incorrect = false
            while (true) {
                val pin = prompt(incorrect) { error ->
                    profilePinErrors += error
                    profilePins.removeFirstOrNull()
                } ?: return LockPinResult.CANCELLED
                val hash = (profile as? LocalProfile)?.pinHash
                if (hash != null && com.edde746.plezy.profiles.verifyPin(pin, hash)) return LockPinResult.VERIFIED
                incorrect = true
            }
        }

        override suspend fun askAppPin(incorrect: Boolean): String? {
            appPinAsks += incorrect
            return appPins.removeFirstOrNull()
        }

        override suspend fun askAppPin(error: String?): String? {
            appPinErrors += error
            return askAppPin(error != null)
        }

        override suspend fun askNewAppPin(): String? {
            onNewAppPin()
            return newAppPin
        }
    }

    val store = LibraryLockStore(
        storage = storage,
        activeProfile = active,
        profiles = profiles,
        pins = pins,
        foreground = foreground,
        nowMillis = { clock() },
        scope = scope,
    )
}
