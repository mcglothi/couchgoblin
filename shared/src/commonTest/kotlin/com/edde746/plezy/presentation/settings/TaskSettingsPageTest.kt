package com.edde746.plezy.presentation.settings

import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.playback.AudioChannels
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fork: Task navigation, inactive saved preferences, discovery and reset share the original settings stores. */
class TaskSettingsPageTest {
    @Test
    fun taskHubIncludesAppearanceAndAllTenSections(): Unit = runTest {
        val fixture = settingsFixture()
        val page = fixture.page(SettingsPageId.HUB)
        runCurrent()
        fixture.checkFailures()
        assertEquals(listOf("section/search") + taskSections().map { "section/${it.first}" }, page.ids)
        assertEquals(10, taskSections().size)
        page.store.activate("section/appearance")
        runCurrent()
        assertEquals(SettingsEvent.Open(SettingsPageId.GENERAL, "section/appearance"), page.events.last())
    }

    @Test
    fun requestRowsKeepSavedValuesAndExplainEachMissingDependency(): Unit = runTest {
        val session = FakeSettingsSession()
        val fixture = settingsFixture(session = session)
        fixture.data.deviceSettings.set(AppSettings.seerrRequests, true)
        fixture.data.deviceSettings.set(AppSettings.showExploreTab, false)
        val page = fixture.page(SettingsPageId.GENERAL, "section/requests")
        runCurrent()
        fixture.checkFailures()
        assertTrue(page.rowOf<SettingToggleRow>("seerr_requests").checked)
        assertEquals("seerr", page.state.inspector.getValue("seerr_requests").dependency)
        assertTrue(page.has("services"))
        assertFalse(page.has("theme"))
        assertEquals("requests#show_explore_tab", settingBlocker("seerr_requests", mapOf(AppSettings.showExploreTab.key to false), true, false)?.second)
        assertEquals("tracker", page.state.inspector.getValue(AppSettings.enableTraktWatchedSync.key).dependency)
        page.store.activate("reset/seerr_requests")
        runCurrent()
        assertEquals(AppSettings.seerrRequests.default, fixture.data.deviceSettings.value(AppSettings.seerrRequests))
    }

    @Test
    fun advancedFiltersKeepValuesAndSearchFindsThemBySymptoms(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        fixture.data.deviceSettings.set(AppSettings.downmixCenterBoost, 4)
        val audio = fixture.page(SettingsPageId.GENERAL, "section/audio")
        runCurrent()
        assertFalse(audio.has("downmix_center_boost"))
        fixture.data.deviceSettings.set(AppSettings.advancedSettings, true)
        runCurrent()
        assertTrue(audio.has("downmix_center_boost"))
        assertNotNull(audio.state.inspector["downmix_center_boost"]?.reason)
        assertEquals(4, fixture.data.deviceSettings.value(AppSettings.downmixCenterBoost))
        fixture.data.deviceSettings.set(AppSettings.advancedSettings, false)
        val linked = fixture.page(SettingsPageId.GENERAL, "section/audio#downmix_center_boost")
        runCurrent()
        assertTrue(linked.has("downmix_center_boost"), "an advanced deep link remains reachable in Basic mode")
        val search = fixture.page(SettingsPageId.GENERAL, "section/search")
        search.store.search("surround", true)
        runCurrent()
        fixture.checkFailures()
        assertEquals(listOf("downmix_center_boost"), search.ids)
        search.store.activate("reset/downmix_center_boost")
        runCurrent()
        assertTrue(search.ids.isEmpty())
        search.store.search("judder", false)
        runCurrent()
        assertTrue(search.has("match_content_frame_rate"))
    }

    @Test
    fun dependenciesResolveWithoutDiscardingSavedPreferences(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val settings = fixture.data.deviceSettings
        settings.set(AppSettings.audioPassthrough, true)
        settings.set(AppSettings.audioNormalization, true)
        settings.set(AppSettings.advancedSettings, true)
        val audio = fixture.page(SettingsPageId.GENERAL, "section/audio")
        runCurrent()
        assertTrue(audio.rowOf<SettingToggleRow>("audio_passthrough").checked)
        assertTrue(audio.rowOf<SettingToggleRow>("audio_passthrough").enabled)
        assertEquals("audio#audio_normalization", audio.state.inspector.getValue("audio_passthrough").dependency)
        settings.set(AppSettings.audioNormalization, false)
        settings.set(AppSettings.audioChannelLimit, AudioChannels.ORIGINAL)
        runCurrent()
        assertNull(audio.state.inspector.getValue("audio_passthrough").reason)
        assertEquals(true, settings.value(AppSettings.audioPassthrough))
        fixture.checkFailures()
    }

    @Test
    fun resolvableHomeSidebarDisplayAndLiveTvDependenciesHaveTargets(): Unit = runTest {
        val values = mapOf<String, Any?>(AppSettings.homeFocusInfo.key to false, AppSettings.sidebarLibraries.key to false, AppSettings.disableDolbyVision.key to true)
        for (id in listOf("home_focus_info_size", "home_focus_info_artwork", "sidebar_library_pins", "display_switch_delay", "dv_conversion_mode", "live_tv_default_favorites")) {
            assertNotNull(settingBlocker(id, values, false, false), id)
        }
        assertNull(settingBlocker("live_tv_default_favorites", values, false, true))
        assertNull(settingBlocker("enable_trakt_scrobble", values, false, false, setOf("trakt")))
    }
}
