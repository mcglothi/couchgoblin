package com.edde746.plezy.presentation.navigation

import com.edde746.plezy.model.MediaBrowserDialect
import com.edde746.plezy.presentation.settings.SettingsPageId
import com.edde746.plezy.servers.LibraryLockConfig
import com.edde746.plezy.servers.LibraryLockEligibility
import com.edde746.plezy.servers.LibraryLockState
import com.edde746.plezy.servers.LockGate
import com.edde746.plezy.trackers.TrackerService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fork: every screen the app lock gates checks its gate, and the navigator asks the lock before opening any of them. */
class LockRoutesTest {
    private fun state(gates: Map<LockGate, Boolean> = emptyMap(), open: Boolean = false) = LibraryLockState(
        config = LibraryLockConfig(ownerProfileId = "owner", gates = gates),
        activeProfileId = "owner",
        unlockedBy = if (open) "owner" else null,
        eligibility = LibraryLockEligibility.PROFILE_PIN,
        isInitialized = true,
    )

    private val connections = listOf(
        Route.Services, Route.TrackerSettings(TrackerService.entries.first()), Route.TrackerLibraryFilter(TrackerService.entries.first()),
        Route.SeerrConnect, Route.SeerrSettings, Route.AddConnection(null), Route.EditConnection("c"), Route.BorrowConnection("p"),
        Route.AddPlexAccount(null), Route.AddMediaBrowser(MediaBrowserDialect.entries.first(), null),
        Route.SettingsPage(SettingsPageId.ACCOUNT_PREFERENCES),
    )
    private val appearance = listOf(SettingsPageId.APPEARANCE, SettingsPageId.THEME, SettingsPageId.CUSTOM_THEME).map { Route.SettingsPage(it) }
    private val playback = listOf(
        SettingsPageId.VIDEO_PLAYBACK, SettingsPageId.SUBTITLE_STYLING, SettingsPageId.SUBTITLE_FONT, SettingsPageId.MPV_CONFIG,
        SettingsPageId.EXTERNAL_PLAYER,
    ).map { Route.SettingsPage(it) }
    private val profiles = listOf(
        Route.ProfileDetail("p"), Route.AddProfile, Route.ProfilePicker(required = false, manage = true),
        Route.SettingsPage(SettingsPageId.PIN_LOCK), Route.SettingsPage(SettingsPageId.SETTINGS_SYNC),
    )

    @Test
    fun everyGatedScreenMapsToItsGate() {
        assertEquals(RouteLock.Settings(null), routeLock(Route.Settings))
        connections.forEach { assertEquals(RouteLock.Settings(LockGate.SETTINGS_CONNECTIONS), routeLock(it), "$it") }
        appearance.forEach { assertEquals(RouteLock.Settings(LockGate.SETTINGS_APPEARANCE), routeLock(it), "$it") }
        playback.forEach { assertEquals(RouteLock.Settings(LockGate.SETTINGS_PLAYBACK), routeLock(it), "$it") }
        profiles.filterNot { it is Route.SettingsPage }
            .forEach { assertEquals(RouteLock.Feature(LockGate.SETTINGS_PROFILES_AND_LOCK), routeLock(it), "$it") }
        assertEquals(RouteLock.Settings(LockGate.SETTINGS_PROFILES_AND_LOCK), routeLock(Route.SettingsPage(SettingsPageId.PIN_LOCK)))
        assertEquals(RouteLock.Settings(LockGate.SETTINGS_PROFILES_AND_LOCK), routeLock(Route.SettingsPage(SettingsPageId.SETTINGS_SYNC)))
        assertEquals(RouteLock.Feature(LockGate.MEDIA_MANAGER), routeLock(Route.Arr()))
        assertEquals(RouteLock.Feature(LockGate.CALENDAR), routeLock(Route.Calendar))
        // Switching profile, sign-in, browsing and playing stay open: no one is locked out of the app.
        listOf(Route.Home, Route.Search, Route.Player, Route.ProfilePicker(required = true), Route.ProfilePicker(required = false))
            .forEach { assertEquals(null, routeLock(it), "$it") }
    }

    @Test
    fun withTheDefaultGatesAllOfSettingsAndTheManagerAreClosed() {
        val locked = state()
        (listOf(Route.Settings, Route.Arr()) + connections + appearance + playback + profiles)
            .forEach { assertTrue(locked.blocksRoute(it), "$it") }
        assertFalse(locked.blocksRoute(Route.Home))
        // Open, nothing is closed.
        val open = state(open = true)
        (listOf(Route.Settings, Route.Arr()) + connections + appearance + playback + profiles)
            .forEach { assertFalse(open.blocksRoute(it), "$it") }
    }

    @Test
    fun withSettingsUngatedEachSectionFollowsItsOwnGate() {
        val locked = state(mapOf(LockGate.SETTINGS to false))
        assertFalse(locked.blocksRoute(Route.Settings))
        assertFalse(locked.blocksRoute(Route.SettingsPage(SettingsPageId.GENERAL)))
        appearance.forEach { assertFalse(locked.blocksRoute(it), "$it: appearance is off by default") }
        playback.forEach { assertFalse(locked.blocksRoute(it), "$it: playback is off by default") }
        connections.forEach { assertTrue(locked.blocksRoute(it), "$it: connections is on by default") }
        profiles.forEach { assertTrue(locked.blocksRoute(it), "$it: profiles and the lock are always gated") }

        val strict = state(mapOf(LockGate.SETTINGS to false, LockGate.SETTINGS_APPEARANCE to true, LockGate.SETTINGS_CONNECTIONS to false))
        appearance.forEach { assertTrue(strict.blocksRoute(it), "$it") }
        connections.forEach { assertFalse(strict.blocksRoute(it), "$it") }
        // A stored "off" for an always-on gate changes nothing.
        val forged = state(mapOf(LockGate.SETTINGS to false, LockGate.SETTINGS_PROFILES_AND_LOCK to false))
        profiles.forEach { assertTrue(forged.blocksRoute(it), "$it") }
    }

    @Test
    fun theManagerFollowsItsGate() {
        assertFalse(state(mapOf(LockGate.MEDIA_MANAGER to false)).blocksRoute(Route.Arr()))
        assertFalse(state(mapOf(LockGate.CALENDAR to false)).blocksRoute(Route.Calendar))
    }

    @Test
    fun theNavigatorAsksTheGuardOnEveryWayIn() {
        val navigator = PlezyNavigator(Route.Home)
        val asked = mutableListOf<Route>()
        navigator.guard = { route ->
            asked += route
            !state().blocksRoute(route)
        }

        navigator.navigate(Route.Arr())
        navigator.replace(Route.SettingsPage(SettingsPageId.THEME))
        navigator.pick(TopLevelDestination.SETTINGS)
        navigator.select(TopLevelDestination.SETTINGS)
        navigator.select(TopLevelDestination.HOME, Route.Services)
        assertEquals(listOf(Route.Home), navigator.backStack.value)
        assertEquals(TopLevelDestination.HOME, navigator.stacks.value.shown)
        assertEquals(
            listOf(Route.Arr(), Route.SettingsPage(SettingsPageId.THEME), Route.Settings, Route.Settings, Route.Home, Route.Services),
            asked,
        )

        // An open screen still opens.
        navigator.navigate(Route.Search)
        assertEquals(TopLevelDestination.SEARCH, navigator.stacks.value.shown)
    }

    @Test
    fun unknownLibraryIsExcludedOnlyWhenAPinLibraryIsLocked() {
        assertTrue(excludedFromPlay("s1:9", setOf("s1:9"), emptySet()))
        assertFalse(excludedFromPlay("s1:3", setOf("s1:9"), emptySet()))
        assertFalse(excludedFromPlay(null, emptySet(), emptySet()))
        assertTrue(excludedFromPlay(null, emptySet(), setOf("s1:9")))
    }

    @Test
    fun aRelockClosesOnlyAVideoFromALibraryOutOfSight() {
        val locked = LibraryLockState(
            config = LibraryLockConfig(lockedKeys = setOf("s1:9"), ownerProfileId = "owner"),
            activeProfileId = "owner",
            eligibility = LibraryLockEligibility.PROFILE_PIN,
            isInitialized = true,
        )
        fun play(library: String?) = com.edde746.plezy.playback.session.PlayRequest.Item(
            com.edde746.plezy.model.ServerId("s1"), "42",
            item = com.edde746.plezy.model.MediaItem(id = "42", backend = com.edde746.plezy.model.BackendKind.PLEX, kind = com.edde746.plezy.model.MediaKind.MOVIE, title = "T", serverId = "s1", libraryId = library),
        )
        assertTrue(locked.closesPlayback(play("9")))
        assertFalse(locked.closesPlayback(play("3")))
        // Without its library, with something locked: closed rather than kept.
        assertTrue(locked.closesPlayback(com.edde746.plezy.playback.session.PlayRequest.Item(com.edde746.plezy.model.ServerId("s1"), "42")))
        assertFalse(locked.closesPlayback(null))
        // Open, or nothing marked: playback stays.
        assertFalse(locked.copy(unlockedBy = "owner").closesPlayback(play("9")))
        assertFalse(locked.copy(config = locked.config.copy(lockedKeys = emptySet())).closesPlayback(play("9")))
    }
}
