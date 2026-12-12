package com.edde746.plezy.presentation.settings

import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A portable row must never silently become an unlabeled raw implementation key in the web manager. */
class SettingsMetadataRegistryTest {
    @Test fun `every portable setting has web metadata`() {
        AppSettings.all.filter { it.policy.export }.forEachIndexed { index, setting ->
            val metadata = SettingsMetadataRegistry.metadata(setting, index)
            assertTrue(metadata.title.isNotBlank(), setting.key)
            assertTrue(metadata.section.isNotBlank(), setting.key)
            assertTrue(metadata.control.isNotBlank(), setting.key)
        }
    }

    @Test fun `remote control port metadata uses number control never slider`() {
        val meta = SettingsMetadataRegistry.metadata(AppSettings.remoteControlPort, 0)
        assertEquals("number", meta.control)
        assertEquals(1.0, meta.step)
        val bounds = AppSettings.numericBounds(AppSettings.remoteControlPort)
        assertEquals(1024.0, bounds?.start)
        assertEquals(65535.0, bounds?.endInclusive)
    }

    @Test fun `controls match semantic setting types`() {
        // Discrete ints -> select with TV options.
        assertEquals("select", SettingsMetadataRegistry.metadata(AppSettings.homePreviewDelay, 0).control)
        assertEquals(listOf("2", "3", "5"), SettingsMetadataRegistry.staticOptions(AppSettings.homePreviewDelay)!!.map { it.value.jsonPrimitive.content })
        assertEquals("select", SettingsMetadataRegistry.metadata(AppSettings.ambientScreensaverMinutes, 0).control)
        assertEquals(listOf("0", "5", "10", "15", "30"), SettingsMetadataRegistry.staticOptions(AppSettings.ambientScreensaverMinutes)!!.map { it.value.jsonPrimitive.content })

        // VideoFitIndexSerializer -> select with 0/1/2 options.
        assertEquals("select", SettingsMetadataRegistry.metadata(AppSettings.defaultBoxFitMode, 0).control)
        assertEquals(listOf("0", "1", "2"), SettingsMetadataRegistry.staticOptions(AppSettings.defaultBoxFitMode)!!.map { it.value.jsonPrimitive.content })

        // StoredNameSerializer settings (including nullable cellular_quality_preset) -> select with allowed options.
        listOf(
            AppSettings.episodePosterMode,
            AppSettings.specialsOrdering,
            AppSettings.audioChannelLimit,
            AppSettings.defaultQualityPreset,
            AppSettings.cellularQualityPreset,
            AppSettings.musicQualityPreset,
        ).forEach { setting ->
            val meta = SettingsMetadataRegistry.metadata(setting, 0)
            assertEquals("select", meta.control, setting.key)
            assertTrue(SettingsMetadataRegistry.staticOptions(setting).orEmpty().isNotEmpty(), setting.key)
        }
        assertTrue(SettingsMetadataRegistry.metadata(AppSettings.cellularQualityPreset, 0).nullable)

        // Colour settings -> color input.
        listOf(AppSettings.subtitleTextColor, AppSettings.subtitleBorderColor, AppSettings.subtitleBackgroundColor).forEach {
            assertEquals("color", SettingsMetadataRegistry.metadata(it, 0).control, it.key)
        }

        // Nullable booleans -> tristate with Auto state.
        listOf(
            AppSettings.allowCasting,
            AppSettings.downloadsInSidebar,
            AppSettings.videoPlayerNavigationEnabled,
            AppSettings.autoPip,
            AppSettings.audioPassthrough,
        ).forEach { setting ->
            val meta = SettingsMetadataRegistry.metadata(setting, 0)
            assertEquals("tristate", meta.control, setting.key)
            assertTrue(meta.nullable, setting.key)
            assertNotNull(meta.nullLabel, setting.key)
        }

        // All seven text_scale_* settings have bounds and range sliders with step 10.
        listOf(
            AppSettings.textScaleTitles,
            AppSettings.textScaleHeaders,
            AppSettings.textScaleMetadata,
            AppSettings.textScaleSettings,
            AppSettings.textScaleSidebar,
            AppSettings.textScaleDescriptions,
            AppSettings.textScaleCards,
        ).forEach { setting ->
            val bounds = AppSettings.numericBounds(setting)
            assertEquals(70.0, bounds?.start, setting.key)
            assertEquals(200.0, bounds?.endInclusive, setting.key)
            val meta = SettingsMetadataRegistry.metadata(setting, 0)
            assertEquals("range", meta.control, setting.key)
            assertEquals(10.0, meta.step, setting.key)
        }

        // Streaming services -> labelled orderedChecklist.
        assertEquals("orderedChecklist", SettingsMetadataRegistry.metadata(AppSettings.streamingServices, 0).control)
        val streamingOpts = SettingsMetadataRegistry.staticOptions(AppSettings.streamingServices)!!
        assertEquals("Netflix", streamingOpts.first { it.value.jsonPrimitive.content == "8" }.label)
        assertFalse(streamingOpts.any { it.label == it.value.jsonPrimitive.content })
    }

    @Test fun `general registry labels match their TV rows`() = runTest {
        val page = settingsFixture().page(SettingsPageId.GENERAL)
        runCurrent()
        val rowsById = page.store.state.value.groups.flatMap { it.rows }.associateBy { it.id }
        listOf(
            AppSettings.appLocale, AppSettings.startupSection, AppSettings.forceTvMode, AppSettings.startInFullscreen,
            AppSettings.remoteControl, AppSettings.webUiEnabled, AppSettings.webUiLock,
            AppSettings.remoteControlPort, AppSettings.remoteControlName,
        ).forEach { setting ->
            val row = rowsById[setting.key] ?: return@forEach
            assertEquals(row.title, SettingsMetadataRegistry.metadata(setting, 0).title, setting.key)
        }
    }
}
