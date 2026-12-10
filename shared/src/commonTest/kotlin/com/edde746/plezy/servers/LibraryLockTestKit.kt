package com.edde746.plezy.servers

import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.PlexHomeProfile
import com.edde746.plezy.profiles.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

class FakeLibraryLockStorage(var config: LibraryLockConfig = LibraryLockConfig()) : LibraryLockStorage {
    var saves = 0

    override suspend fun load(): LibraryLockConfig = config

    override suspend fun save(config: LibraryLockConfig) {
        saves++
        this.config = config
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
 * A [LibraryLockStore] over fakes: [active] profile, [foreground], a clock in [now], and a PIN check that answers
 * [pinAnswer] and records whose PIN was asked for in [pinAskedFor].
 */
class LockHarness(
    scope: CoroutineScope,
    config: LibraryLockConfig = LibraryLockConfig(),
    activeProfile: Profile? = parentProfile,
    allProfiles: List<Profile> = listOf(parentProfile, kidProfile),
) {
    val storage = FakeLibraryLockStorage(config)
    val active = MutableStateFlow(activeProfile)
    val profiles = MutableStateFlow(allProfiles)
    val foreground = MutableStateFlow(true)
    var now = 0L
    var pinAnswer = LockPinResult.VERIFIED
    val pinAskedFor = mutableListOf<String>()

    val store = LibraryLockStore(
        storage = storage,
        activeProfile = active,
        profiles = profiles,
        verifyPin = { profile ->
            pinAskedFor += profile.id
            pinAnswer
        },
        foreground = foreground,
        nowMillis = { now },
        scope = scope,
    )
}
