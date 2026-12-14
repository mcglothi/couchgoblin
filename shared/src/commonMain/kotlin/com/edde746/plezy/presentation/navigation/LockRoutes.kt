package com.edde746.plezy.presentation.navigation

import com.edde746.plezy.playback.session.PlayRequest
import com.edde746.plezy.presentation.settings.SettingsPageId
import com.edde746.plezy.servers.LibraryLockState
import com.edde746.plezy.servers.LockGate

/** Fork: how a screen falls under the app lock: a part of Settings ([section], null for none of its own), or a feature [gate]. */
sealed interface RouteLock {
    data class Settings(val section: LockGate?) : RouteLock

    data class Feature(val gate: LockGate) : RouteLock
}

/** Fork: the Settings section a settings page belongs to, for the app lock; null where only "All of Settings" applies. */
fun settingsSection(page: SettingsPageId): LockGate? = when (page) {
    SettingsPageId.APPEARANCE, SettingsPageId.SIDEBAR_EDITOR, SettingsPageId.THEME, SettingsPageId.CUSTOM_THEME -> LockGate.SETTINGS_APPEARANCE
    SettingsPageId.VIDEO_PLAYBACK, SettingsPageId.SUBTITLE_STYLING, SettingsPageId.SUBTITLE_FONT, SettingsPageId.MPV_CONFIG,
    SettingsPageId.EXTERNAL_PLAYER -> LockGate.SETTINGS_PLAYBACK
    SettingsPageId.ACCOUNT_PREFERENCES -> LockGate.SETTINGS_CONNECTIONS
    SettingsPageId.PIN_LOCK, SettingsPageId.SETTINGS_SYNC -> LockGate.SETTINGS_PROFILES_AND_LOCK
    SettingsPageId.HUB, SettingsPageId.GENERAL, SettingsPageId.ABOUT, SettingsPageId.KEYBOARD_SHORTCUTS, SettingsPageId.LOGS,
    SettingsPageId.MANAGE_LIBRARIES, SettingsPageId.LICENSES -> null
}

/**
 * Fork: the app lock over [route]: Settings and its pages, the connection, tracker and Seerr settings (Connections), the
 * profile screens that change profiles (Profiles and the lock), and Media Manager. Null for a screen the lock leaves
 * alone. The sign-in and the profile picker a switch needs stay open: no one is locked out of the app itself.
 */
fun routeLock(route: Route): RouteLock? = when (route) {
    Route.Settings -> RouteLock.Settings(null)
    is Route.SettingsPage -> RouteLock.Settings(settingsSection(route.page))
    Route.Services, is Route.TrackerSettings, is Route.TrackerLibraryFilter, Route.SeerrConnect, Route.SeerrSettings,
    is Route.AddConnection, is Route.EditConnection, is Route.BorrowConnection, is Route.AddPlexAccount, is Route.AddMediaBrowser,
    -> RouteLock.Settings(LockGate.SETTINGS_CONNECTIONS)
    is Route.ProfileDetail, Route.AddProfile -> RouteLock.Feature(LockGate.SETTINGS_PROFILES_AND_LOCK)
    is Route.ProfilePicker -> if (route.manage) RouteLock.Feature(LockGate.SETTINGS_PROFILES_AND_LOCK) else null
    is Route.Arr -> RouteLock.Feature(LockGate.MEDIA_MANAGER)
    Route.Calendar -> RouteLock.Feature(LockGate.CALENDAR)
    else -> null
}

/** Fork: whether the app lock keeps [route] closed now. */
fun LibraryLockState.blocksRoute(route: Route): Boolean = when (val lock = routeLock(route)) {
    null -> false
    is RouteLock.Settings -> blocksSettings(lock.section)
    is RouteLock.Feature -> blocks(lock.gate)
}

/**
 * Fork: whether the video [playing] must close as the lock closes: it's from a "Requires PIN" library now out of sight,
 * or, with any library out of sight, from a library it doesn't name (a played item without its library is not kept). Live
 * TV and plain URLs belong to no library.
 */
fun LibraryLockState.closesPlayback(playing: PlayRequest?): Boolean {
    val item = playing as? PlayRequest.Item ?: return false
    val out = lockedOutKeys
    return excludedFromPlay(item.item?.libraryGlobalKey, emptySet(), out)
}

/**
 * Whether an item must stay out of a play request. A missing library is safe only while no PIN-protected library is
 * locked: Jellyfin and Emby cannot always supply the library key, so keeping an unknown item then could bypass it.
 */
fun excludedFromPlay(libraryKey: String?, hidden: Set<String>, lockedOut: Set<String>): Boolean =
    if (libraryKey == null) lockedOut.isNotEmpty() else libraryKey in hidden || libraryKey in lockedOut
