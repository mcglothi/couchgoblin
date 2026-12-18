package com.edde746.plezy.presentation.settings

import com.edde746.plezy.model.FormFactor
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fork: Focused tests for natural-language, legacy, translated, and negative settings search queries. */
class SettingsSearchTest {
    private val homePosterRow = SettingSliderRow("size/home.poster", "Posters", 100.0, 75.0, 150.0, 14, "100%", "Smaller", "Larger")
    private val homeLandscapeRow = SettingSliderRow("size/home.landscape", "Landscape", 100.0, 75.0, 150.0, 14, "100%", "Smaller", "Larger")
    private val libraryPosterRow = SettingSliderRow("size/library.poster", "Posters", 100.0, 75.0, 150.0, 14, "100%", "Smaller", "Larger")
    private val episodePosterRow = SettingChoiceRow("episode_poster_mode", "Episode poster mode", null, emptyList())
    private val trailerRow = SettingToggleRow("home_trailer_previews", "Trailer previews", "Play Plex trailer extras behind the focused title on Home.", false)
    private val themeMusicRow = SettingToggleRow("theme_music", "Theme music", "Play a show's Plex theme quietly while viewing its details or seasons.", false)
    private val appThemeRow = SettingLinkRow("theme", "Theme", null)
    private val nightModeRow = SettingToggleRow("night_mode", "Night mode", "Evens out loud effects and quiet dialogue for late-night listening.", false)
    private val centerBoostRow = SettingNumberRow("downmix_center_boost", "Centre channel boost", "0 dB", 0, 0, 12, "dB", "0")
    private val downmixStyleRow = SettingChoiceRow("downmix_style", "Downmix style", null, emptyList())
    private val passthroughRow = SettingToggleRow("audio_passthrough", "Audio passthrough", "Send untouched surround audio to a receiver.", true)
    private val editSidebarRow = SettingLinkRow("edit_sidebar", "Edit sidebar", "OK toggles visibility.")
    private val subtitleStylingRow = SettingLinkRow("subtitle_styling", "Subtitle styling", "Customize subtitle appearance.")
    private val assOverrideRow = SettingChoiceRow("sub_ass_override", "ASS subtitle override", null, emptyList())
    private val hideSpoilersRow = SettingToggleRow("hide_spoilers", "Hide spoilers", "Blur unwatched episode thumbnails and descriptions.", false)

    @Test
    fun naturalQueriesFindRelevantRowsWithoutBroadMatches() {
        assertTrue(settingsMatches(homePosterRow, "make posters bigger"))
        assertTrue(settingsMatches(libraryPosterRow, "make posters bigger"))
        assertFalse(settingsMatches(episodePosterRow, "make posters bigger"))
        assertFalse(settingsMatches(homeLandscapeRow, "make posters bigger"))

        assertTrue(settingsMatches(homePosterRow, "home card size"))
        assertTrue(settingsMatches(homeLandscapeRow, "home card size"))
        assertFalse(settingsMatches(libraryPosterRow, "home card size"))

        assertTrue(settingsMatches(trailerRow, "stop trailers"))
        assertFalse(settingsMatches(themeMusicRow, "stop trailers"))

        assertTrue(settingsMatches(themeMusicRow, "turn off theme music"))
        assertFalse(settingsMatches(appThemeRow, "turn off theme music"))

        assertTrue(settingsMatches(nightModeRow, "dialogue too quiet"))
        assertTrue(settingsMatches(centerBoostRow, "dialogue too quiet"))
        assertTrue(settingsMatches(downmixStyleRow, "dialogue too quiet"))
        assertFalse(settingsMatches(passthroughRow, "dialogue too quiet"))
        assertFalse(settingsMatches(themeMusicRow, "dialogue too quiet"))

        assertTrue(settingsMatches(editSidebarRow, "hide sidebar"))
        assertFalse(settingsMatches(trailerRow, "hide sidebar"))

        assertTrue(settingsMatches(subtitleStylingRow, "change subtitles"))
        assertTrue(settingsMatches(assOverrideRow, "change subtitles"))
        assertFalse(settingsMatches(passthroughRow, "change subtitles"))
    }

    @Test
    fun punctuationTokenizationAndFillerFallbackBehaveCleanly() {
        assertTrue(settingsMatches(subtitleStylingRow, "change, subtitles!"))
        assertTrue(settingsMatches(homePosterRow, "home-card/size?"))
        assertTrue(settingsMatches(themeMusicRow, "turn-off: theme music..."))

        // Filler-only query keeps the token instead of matching every row.
        assertTrue(settingsMatches(hideSpoilersRow, "hide"))
        assertFalse(settingsMatches(passthroughRow, "hide"))

        // Blank preserves changed-only search; punctuation-only does not match everything.
        assertTrue(settingsMatches(passthroughRow, ""))
        assertFalse(settingsMatches(passthroughRow, "???"))
    }

    @Test
    fun legacyAliasesTranslatedQueriesAndMissesWork() {
        val frameRateRow = SettingToggleRow("match_content_frame_rate", "Match content frame rate", null, false)
        val seerrRow = SettingToggleRow("seerr_requests", "Requests", null, false)
        val youtubeRow = SettingToggleRow("show_youtube_tab", "YouTube", null, false)

        assertTrue(settingsMatches(frameRateRow, "judder"))
        assertTrue(settingsMatches(centerBoostRow, "surround"))
        assertTrue(settingsMatches(subtitleStylingRow, "captions"))
        assertTrue(settingsMatches(seerrRow, "radarr"))
        assertTrue(settingsMatches(appThemeRow, "halo"))
        assertTrue(settingsMatches(editSidebarRow, "shortcuts"))
        assertTrue(settingsMatches(youtubeRow, "piped"))

        // Theme music does not inherit visual theme aliases.
        assertFalse(settingsMatches(themeMusicRow, "halo"))

        // Translated labels remain searchable.
        val germanSubtitles = SettingLinkRow("subtitle_styling", "Untertitel-Stil", "Aussehen anpassen")
        val japaneseSubtitles = SettingLinkRow("subtitle_styling", "字幕スタイル", null)
        assertTrue(settingsMatches(germanSubtitles, "untertitel-stil"))
        assertTrue(settingsMatches(japaneseSubtitles, "字幕スタイル"))

        // Unrelated queries miss cleanly.
        assertFalse(settingsMatches(homePosterRow, "bluetooth headphones"))
        assertFalse(settingsMatches(editSidebarRow, "dolby vision"))
    }

    @Test
    fun taskSearchPageReturnsRelevantRowsForCoreQueries(): Unit = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true, formFactor = FormFactor.TV))
        val search = fixture.page(SettingsPageId.GENERAL, "section/search")

        fun runSearch(query: String): List<String> {
            search.store.search(query, false)
            runCurrent()
            return search.ids
        }

        val homeIds = runSearch("home")
        assertTrue(homeIds.first().startsWith("home_"), "Direct Home controls should lead, got ${homeIds.first()}")
        assertTrue("size/home.poster" in homeIds)
        assertTrue("home_trailer_previews" in homeIds)
        assertFalse("audio_passthrough" in homeIds)

        val sidebarIds = runSearch("sidebar")
        assertTrue("edit_sidebar" in sidebarIds)
        assertTrue("sidebar_libraries" in sidebarIds)
        assertFalse("subtitle_styling" in sidebarIds)

        val trailerIds = runSearch("trailers")
        assertTrue("home_trailer_previews" in trailerIds)
        assertFalse("theme_music" in trailerIds)

        val audioIds = runSearch("audio")
        assertTrue("audio_passthrough" in audioIds)
        assertTrue("night_mode" in audioIds)
        assertTrue("downmix_center_boost" in audioIds)
        assertFalse("edit_sidebar" in audioIds)

        val subtitleIds = runSearch("subtitles")
        assertTrue("subtitle_styling" in subtitleIds)
        assertFalse("audio_passthrough" in subtitleIds)

        assertTrue("size/home.poster" in runSearch("make posters bigger"))
        assertTrue("home_trailer_previews" in runSearch("stop trailers"))
        assertTrue("size/home.poster" in runSearch("home card size"))
        assertTrue("theme_music" in runSearch("turn off theme music"))
        assertTrue("night_mode" in runSearch("dialogue too quiet"))
        assertTrue("downmix_center_boost" in runSearch("dialogue too quiet"))
        assertTrue("edit_sidebar" in runSearch("hide sidebar"))
        assertTrue("subtitle_styling" in runSearch("change subtitles"))
        assertTrue(runSearch("completely unrelated xylophone").isEmpty())

        fixture.checkFailures()
    }
}
