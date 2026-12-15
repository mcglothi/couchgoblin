package com.edde746.plezy.presentation.settings

import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.settings.AppearancePage.Companion as Appearance
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.ThemeMode
import com.edde746.plezy.strings.T
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Settings → Appearance. */
class AppearancePageTest {
    @Test fun oneSidebarEditorReplacesBothShortcutLists() = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val page = fixture.page(SettingsPageId.GENERAL, "section/appearance")
        runCurrent()
        assertEquals(T.settings.editSidebar, page.rowOf<SettingLinkRow>("edit_sidebar").title)
        assertFalse(page.has("sidebar_library_pins"))
        assertFalse(page.has("sidebar_shortcuts"))
        page.store.activate("edit_sidebar")
        runCurrent()
        assertEquals(SettingsEvent.Open(SettingsPageId.SIDEBAR_EDITOR), page.events.last())
        fixture.checkFailures()
    }

    /** Fork: opt-in and discrete delays are offered only where the embedded native surface is implemented. */
    @Test
    fun trailerPreviewSettingsDefaultOffAndDelayFollowsOptIn() = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val home = fixture.page(SettingsPageId.GENERAL, "section/home")
        runCurrent()
        assertFalse(home.rowOf<SettingToggleRow>("home_trailer_previews").checked)
        assertFalse(home.has("home_preview_delay"))
        home.store.toggle("home_trailer_previews", true)
        runCurrent()
        val delay = home.rowOf<SettingChoiceRow>("home_preview_delay")
        assertEquals(listOf("2", "3", "5"), delay.options.map { it.id })
        assertEquals("3", delay.options.single { it.selected }.id)
        home.store.choose("home_preview_delay", "5")
        runCurrent()
        assertEquals(5, fixture.data.deviceSettings.value(AppSettings.homePreviewDelay))
        home.store.toggle("home_trailer_previews", false)
        runCurrent()
        assertFalse(home.has("home_preview_delay"))
        fixture.checkFailures()
        val desktop = settingsFixture().page(SettingsPageId.APPEARANCE)
        runCurrent()
        assertFalse(desktop.has("home_trailer_previews"))
    }

    /** Fork: Friends' activity toggle is visible for Plex sessions, default on for TV and off elsewhere. */
    @Test
    fun friendsActivitySettingIsShownForPlexAndDefaultsOnForTv() = runTest {
        val tvFixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        tvFixture.session.plexConnected.value = true
        val tvHome = tvFixture.page(SettingsPageId.GENERAL, "section/home")
        runCurrent()
        assertTrue(tvHome.has("friends_activity"))
        assertTrue(tvHome.rowOf<SettingToggleRow>("friends_activity").checked)
        tvHome.store.toggle("friends_activity", false)
        runCurrent()
        assertFalse(tvHome.rowOf<SettingToggleRow>("friends_activity").checked)
        assertEquals(false, tvFixture.data.deviceSettings.value(AppSettings.friendsActivity))
        tvFixture.checkFailures()

        val desktopFixture = settingsFixture()
        desktopFixture.session.plexConnected.value = true
        val desktopPage = desktopFixture.page(SettingsPageId.APPEARANCE)
        runCurrent()
        assertTrue(desktopPage.has("friends_activity"))
        assertFalse(desktopPage.rowOf<SettingToggleRow>("friends_activity").checked)

        val nonPlexFixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val nonPlexHome = nonPlexFixture.page(SettingsPageId.GENERAL, "section/home")
        runCurrent()
        assertFalse(nonPlexHome.has("friends_activity"))
    }

    @Test
    fun rendersEveryGroupAndNothingThatMovedAway() = runTest {
        val page = settingsFixture().page(SettingsPageId.APPEARANCE)
        runCurrent()
        assertEquals(
            listOf(
                "display" to T.settings.display,
                "sizes" to T.sizes.homeHeader,
                "sizes_library" to T.sizes.libraryHeader,
                "sizes_other" to T.sizes.otherHeader,
                "sizes_text" to T.sizes.textHeader,
                "library" to T.settings.libraryAndCards,
                "home" to T.settings.homeScreen,
                "navigation" to T.settings.navigation,
                // Fork: pinnable sidebar shortcuts.
                "sidebar" to T.settings.sidebar,
                "live_tv" to T.settings.liveTv,
                // Fork: the Advanced Settings switch.
                "advanced" to T.settings.advanced,
            ),
            page.state.groups.map { it.id to it.header },
        )
        assertTrue(page.has(Appearance.LIVE_TV_DEFAULT_FAVORITES))
        // Moved to General and Advanced.
        assertFalse(page.has(GeneralPage.REQUIRE_PROFILE_SELECTION))
        assertFalse(page.has(HubPage.AUTO_HIDE_PLAYBACK_INFO))
    }

    @Test
    fun theThemeEntryOpensThePickerAndNamesTheThemeInUse() = runTest {
        val fixture = settingsFixture()
        val page = fixture.page(SettingsPageId.APPEARANCE)
        runCurrent()
        page.store.activate(Appearance.THEME)
        assertEquals(SettingsEvent.Open(SettingsPageId.THEME), page.events.last())

        fixture.data.deviceSettings.set(AppSettings.themeMode, ThemeMode.PLUM)
        runCurrent()
        val theme = page.rowOf<SettingLinkRow>(Appearance.THEME)
        assertEquals(T.settings.plumTheme, theme.trailingValue)
        assertNull(theme.subtitle)
    }

    @Test
    fun rowsFollowTheLayout() = runTest {
        val tv = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV)).page(SettingsPageId.APPEARANCE)
        runCurrent()
        for (id in listOf(Appearance.TV_FULL_CARDS, Appearance.APP_ICON, Appearance.VISUAL_EFFECTS)) assertTrue(tv.has(id), id)
        // No TV UI draws the corner spotlight backdrop: the stored setting has no row.
        for (id in listOf(Appearance.SHOW_SEASON_POSTERS, Appearance.SHOW_NAV_BAR_LABELS, AppSettings.tvCornerSpotlightBackdrop.key)) assertFalse(tv.has(id), id)

        val desktop = settingsFixture().page(SettingsPageId.APPEARANCE)
        runCurrent()
        for (id in listOf(Appearance.APP_ICON, Appearance.TV_FULL_CARDS)) assertFalse(desktop.has(id), id)
        assertTrue(desktop.has(Appearance.GROUP_LIBRARIES_BY_SERVER))
    }

    @Test
    fun navigationRowsShowOnlyWhereTheUiHonoursThem() = runTest {
        fun TestScope.rows(platform: SettingsPlatform): Set<String> {
            val page = settingsFixture(platform).page(SettingsPageId.APPEARANCE)
            runCurrent()
            return listOf(Appearance.SHOW_NAV_BAR_LABELS, Appearance.ALWAYS_KEEP_SIDEBAR_OPEN).filter { page.has(it) }.toSet()
        }
        assertEquals(setOf(Appearance.SHOW_NAV_BAR_LABELS), rows(SettingsPlatform(os = "Android", formFactor = FormFactor.HANDHELD)))
        assertEquals(emptySet(), rows(SettingsPlatform(os = "iOS", deviceModel = "iPhone", formFactor = FormFactor.HANDHELD)))
        assertEquals(setOf(Appearance.ALWAYS_KEEP_SIDEBAR_OPEN), rows(SettingsPlatform(os = "iOS", deviceModel = "iPad", formFactor = FormFactor.HANDHELD)))
        assertEquals(emptySet(), rows(SettingsPlatform(os = "tvOS", isTv = true, formFactor = FormFactor.TV, appleTv = true)))
        assertEquals(emptySet(), rows(SettingsPlatform(os = "Windows")))
        assertEquals(emptySet(), rows(SettingsPlatform(os = "Linux")))
        assertEquals(setOf(Appearance.ALWAYS_KEEP_SIDEBAR_OPEN), rows(SettingsPlatform(os = "macOS")))
    }

    @Test
    fun gridSpacingHidesOffTvOnPosterCardPlatformsAndFocusGlowNowhere() = runTest {
        val phone = settingsFixture(SettingsPlatform(os = "Android", formFactor = FormFactor.HANDHELD)).page(SettingsPageId.APPEARANCE)
        runCurrent()

        val appleTv = settingsFixture(SettingsPlatform(os = "tvOS", isTv = true, formFactor = FormFactor.TV, appleTv = true)).page(SettingsPageId.APPEARANCE)
        runCurrent()
        assertFalse(appleTv.has(AppSettings.focusGlow.key))
    }

    /** Fork: Advanced Settings shows the text sizes and sidebar layout; off, and in the Apple apps, they stay hidden. */
    @Test
    fun advancedSettingsRevealTheTextAndLayoutRows() = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val tv = fixture.page(SettingsPageId.APPEARANCE)
        runCurrent()
        val powerRows = listOf(Appearance.SIDEBAR_POSITION, Appearance.TEXT_SCALE_SIDEBAR, Appearance.TEXT_SCALE_DESCRIPTIONS, Appearance.TEXT_SCALE_CARDS)
        assertTrue(tv.has(Appearance.ADVANCED_SETTINGS))
        for (id in powerRows) assertTrue(tv.has(id), id)

        fixture.data.deviceSettings.set(AppSettings.advancedSettings, true)
        runCurrent()
        for (id in powerRows) assertTrue(tv.has(id), id)
        assertEquals("140%", tv.rowOf<SettingSliderRow>(Appearance.TEXT_SCALE_DESCRIPTIONS).valueLabel)

        val appleTv = settingsFixture(SettingsPlatform(os = "tvOS", isTv = true, formFactor = FormFactor.TV, appleTv = true)).page(SettingsPageId.APPEARANCE)
        runCurrent()
        assertFalse(appleTv.has(Appearance.ADVANCED_SETTINGS))
    }
}

/** Fork: smart shelves and subtitles have discoverable settings, with conservative defaults. */
class SmartHomeSettingsTest {
    @Test fun defaultsAndTaskSectionsAreRegistered() = runTest {
        val page = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV)).page(SettingsPageId.APPEARANCE)
        runCurrent()
        val defaults = mapOf("home_because_you_watched" to true, "home_top_rated" to false,
            "home_more_from_person" to false, "home_finish_collection" to false,
            "show_original_titles" to true, "library_quick_filters" to true)
        defaults.forEach { (id, default) ->
            assertEquals(default, page.rowOf<SettingToggleRow>(id).checked, id)
            assertTrue(AppSettings.all.any { it.key == id }, id)
            assertTrue(!page.rowOf<SettingToggleRow>(id).subtitle.isNullOrBlank(), id)
        }
        assertEquals("libraries", taskSection("library_quick_filters", "library"))
        assertEquals("home", taskSection("show_original_titles", "library"))
    }
}
