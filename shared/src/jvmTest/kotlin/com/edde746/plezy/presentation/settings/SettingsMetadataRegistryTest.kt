package com.edde746.plezy.presentation.settings

import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
