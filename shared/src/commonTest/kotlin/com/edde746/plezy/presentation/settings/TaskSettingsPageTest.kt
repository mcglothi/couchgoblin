package com.edde746.plezy.presentation.settings

import com.edde746.plezy.model.FormFactor
import dev.edde746.mpv.engine.AudioChannels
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
    /** Fork: the TV default passthrough blocks night mode, preserving the opt-in value and the legacy fold. */
    @Test
    fun audioAndAmbientPreferencesHaveRowsAndExplainTheirDependencies(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val settings = fixture.data.deviceSettings
        val audio = fixture.page(SettingsPageId.GENERAL, "section/audio")
        val home = fixture.page(SettingsPageId.GENERAL, "section/home")
        val choices = fixture.collect(fixture.graph.playerPreferences.choices)
        runCurrent()
        assertFalse(settings.value(AppSettings.nightMode))
        assertEquals(0, settings.value(AppSettings.ambientScreensaverMinutes))
        assertTrue(home.has("ambient_screensaver_minutes"))
        assertEquals("audio#audio_passthrough", audio.state.inspector.getValue("night_mode").dependency)
        assertEquals("audio#audio_channel_limit", audio.state.inspector.getValue("downmix_style").dependency)
        settings.set(AppSettings.nightMode, true)
        settings.set(AppSettings.audioPassthrough, false)
        settings.set(AppSettings.audioChannelLimit, AudioChannels.STEREO)
        settings.set(AppSettings.downmixCenterBoost, 4)
        runCurrent()
        assertNull(audio.state.inspector.getValue("night_mode").reason)
        assertNull(audio.state.inspector.getValue("downmix_style").reason)
        assertTrue(settings.value(AppSettings.nightMode))
        // Night mode rides the engine's loudness normalization; dialogue boost is the downmix's centre gain.
        assertTrue(choices.last().nightMode)
        assertEquals(4, choices.last().downmix.centerBoostDb)
        // Surround-encoded is hidden since the mpv-engine library has no matrix hook; Standard folds at 0 dB.
        audio.store.choose("downmix_style", "STANDARD")
        home.store.choose("ambient_screensaver_minutes", "5")
        runCurrent()
        assertEquals(0, choices.last().downmix.centerBoostDb)
        assertEquals(5, settings.value(AppSettings.ambientScreensaverMinutes))
        assertEquals(4, settings.value(AppSettings.downmixCenterBoost))
        fixture.checkFailures()
    }

    /** Fork: live integrations are discoverable, resettable device settings under Connections. */
    @Test
    fun liveServiceSettingsAreOptionalAndHaveInspectors(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val page = fixture.page(SettingsPageId.GENERAL, "section/connections")
        runCurrent()
        for (setting in listOf(AppSettings.downloadClientsEnabled, AppSettings.tautulliActivityEnabled)) {
            assertTrue(setting in AppSettings.all)
            assertTrue(page.rowOf<SettingToggleRow>(setting.key).checked)
            assertNotNull(page.state.inspector[setting.key]?.description)
            page.store.toggle(setting.key, false)
            runCurrent()
            assertFalse(fixture.data.deviceSettings.value(setting))
            assertTrue(page.state.inspector.getValue(setting.key).modified)
            page.store.activate("reset/${setting.key}")
            runCurrent()
            assertTrue(fixture.data.deviceSettings.value(setting))
        }
        fixture.checkFailures()
    }

    /** Fork: both manual and automatically reduced tiers explain the preview block without changing the opt-in. */
    @Test
    fun previewBlockerMatchesEffectiveEffectsTier() {
        val base = mapOf<String, Any?>(AppSettings.homeFocusInfo.key to true)
        val reduced = base + (AppSettings.visualEffects.key to com.edde746.plezy.settings.VisualEffects.REDUCED)
        val auto = base + (AppSettings.visualEffects.key to com.edde746.plezy.settings.VisualEffects.AUTO)
        val full = base + (AppSettings.visualEffects.key to com.edde746.plezy.settings.VisualEffects.FULL)
        for (id in listOf("home_trailer_previews", "home_preview_delay")) {
            assertEquals("appearance#visual_effects", settingBlocker(id, reduced, false, false)?.second)
            assertEquals("appearance#visual_effects", settingBlocker(id, auto, false, false, lowEndHardware = true)?.second)
            assertNull(settingBlocker(id, full, false, false, lowEndHardware = true))
            assertNull(settingBlocker(id, auto, false, false))
            assertEquals("home#home_focus_info", settingBlocker(id, full + (AppSettings.homeFocusInfo.key to false), false, false)?.second)
            assertEquals("home", taskSection(id, "home"))
        }
    }

    /** Fork: Search Seerr defaults on without adding a fresh install setup badge; its inspector still explains setup. */
    @Test
    fun inertSeerrSearchHasNoFreshInstallWarningBadge(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val hub = fixture.page(SettingsPageId.HUB)
        val requests = fixture.page(SettingsPageId.GENERAL, "section/requests")
        runCurrent()
        fixture.checkFailures()
        assertTrue(fixture.data.deviceSettings.value(AppSettings.searchSeerr))
        assertNull(hub.rowOf<SettingLinkRow>("section/requests").subtitle)
        assertEquals("seerr", requests.state.inspector.getValue("search_seerr").dependency)
    }

    @Test
    fun inspectorReevaluatesDefaultsWhenOnlyDeviceFactsChange(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", formFactor = FormFactor.HANDHELD))
        val settings = fixture.data.deviceSettings
        settings.set(AppSettings.gridSpacing, AppSettings.defaultGridSpacing(true))
        val facts = kotlinx.coroutines.flow.MutableStateFlow(fixture.stores.facts)
        val source = object : RowPageStore(settings, backgroundScope, { "Appearance" }) {
            init { start(listOf(AppSettings.gridSpacing)) }
            override fun build(rows: Rows) = listOf(SettingsGroup("library", null, listOf(SettingLinkRow("grid_spacing", "Grid spacing", null))))
        }
        val page = TaskSettingsPage(listOf(source), settings, "appearance", backgroundScope,
            kotlinx.coroutines.flow.flowOf(false), kotlinx.coroutines.flow.flowOf(false), kotlinx.coroutines.flow.flowOf(emptySet()), facts = facts)
        runCurrent()
        assertTrue(page.state.value.inspector.getValue("grid_spacing").modified)
        val unchanged = source.state.value
        facts.value = facts.value.copy(formFactor = FormFactor.TV)
        runCurrent()
        assertFalse(page.state.value.inspector.getValue("grid_spacing").modified)
        kotlin.test.assertSame(unchanged, source.state.value)
        page.release()
        fixture.checkFailures()
    }

    @Test
    fun resettingZoomScopeKeepsTheGlobalFallback(): Unit = runTest {
        val fixture = settingsFixture()
        val settings = fixture.data.deviceSettings
        settings.set(AppSettings.advancedSettings, true)
        val page = fixture.page(SettingsPageId.GENERAL, "section/playback")
        runCurrent()
        page.store.choose("video_zoom_scope", com.edde746.plezy.settings.PlayerSettingScope.TITLE.name)
        runCurrent()
        settings.set(AppSettings.defaultVideoZoom, 1.5)
        page.store.activate("reset/video_zoom_scope")
        runCurrent()
        fixture.checkFailures()
        assertEquals(AppSettings.videoZoomScope.default, settings.value(AppSettings.videoZoomScope))
        assertEquals(1.5, settings.value(AppSettings.defaultVideoZoom))
    }

    @Test
    fun aliasesResolveToStoredKeys() {
        assertEquals("app_locale", settingKey("language"))
        assertEquals(AppSettings.allowCasting.key, settingKey("cast_allow"))
        assertEquals(AppSettings.watchPartyRelayUrl.key, settingKey("watch_together_relay"))
    }

    @Test
    fun explicitTvDefaultsAreNotModified(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        fixture.data.deviceSettings.set(AppSettings.audioPassthrough, true)
        fixture.data.deviceSettings.set(AppSettings.videoPlayerNavigationEnabled, true)
        fixture.data.deviceSettings.set(AppSettings.gridSpacing, AppSettings.defaultGridSpacing(true))
        val audio = fixture.page(SettingsPageId.GENERAL, "section/audio")
        val appearance = fixture.page(SettingsPageId.GENERAL, "section/appearance")
        runCurrent()
        fixture.checkFailures()
        assertFalse(audio.state.inspector.getValue("audio_passthrough").modified)
        assertFalse(settingModified("video_player_navigation", true, null, fixture.stores.facts))
    }

    @Test
    fun appleHubKeepsLegacyAdvancedNavigation(): Unit = runTest {
        for (os in listOf("ios", "macos", "tvos")) {
            val fixture = settingsFixture(SettingsPlatform(os = os))
            val hub = fixture.page(SettingsPageId.HUB)
            runCurrent()
            fixture.checkFailures()
            assertTrue(hub.has("debug_logging"))
            assertTrue(hub.has("appearance"))
            assertFalse(hub.has("section/search"))
        }
    }

    @Test
    fun taskHubIncludesAppearanceAndAllTenSections(): Unit = runTest {
        val fixture = settingsFixture()
        val page = fixture.page(SettingsPageId.HUB)
        runCurrent()
        fixture.checkFailures()
        assertEquals(listOf("section/search") + taskSections().map { "section/${it.first}" }, page.ids)
        assertEquals(11, taskSections().size)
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
        assertFalse(page.has("services"))
        assertFalse(page.has("theme"))
        assertEquals("requests#show_explore_tab", settingBlocker("seerr_requests", mapOf(AppSettings.showExploreTab.key to false), true, false)?.second)
        val playback = fixture.page(SettingsPageId.GENERAL, "section/playback")
        val connections = fixture.page(SettingsPageId.GENERAL, "section/connections")
        runCurrent()
        assertEquals("tracker", playback.state.inspector.getValue(AppSettings.enableTraktWatchedSync.key).dependency)
        assertTrue(connections.has("services"))
        page.store.activate("reset/seerr_requests")
        runCurrent()
        assertEquals(AppSettings.seerrRequests.default, fixture.data.deviceSettings.value(AppSettings.seerrRequests))
    }

    @Test
    fun advancedFiltersKeepValuesAndSearchFindsThemBySymptoms(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        fixture.data.deviceSettings.set(AppSettings.advancedSettings, false)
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
