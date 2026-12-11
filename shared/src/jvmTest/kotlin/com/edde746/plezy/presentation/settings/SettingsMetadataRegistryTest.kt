package com.edde746.plezy.presentation.settings

import com.edde746.plezy.settings.AppSettings
import kotlin.test.Test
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
}
