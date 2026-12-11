package com.edde746.plezy.presentation.settings

import com.edde746.plezy.settings.AppSetting
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.SettingsSections
import com.edde746.plezy.strings.T
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind

/**
 * Web-facing metadata lives beside the TV settings model.  It is deliberately total for portable settings: additions
 * get a readable TV-style fallback until the row supplies a more specific title/caption.
 */
data class WebSettingMetadata(val title: String, val description: String?, val section: String, val order: Int, val control: String)
object SettingsMetadataRegistry {
    fun metadata(setting: AppSetting<*>, order: Int): WebSettingMetadata {
        val key = setting.key
        val title = when (key) {
            AppSettings.remoteControlPort.key -> T.settings.remoteControlPort
            AppSettings.webUiEnabled.key -> T.settings.webConfiguration
            else -> key.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
        }
        val section = when (SettingsSections.page(key)) {
            SettingsPageId.APPEARANCE -> "Appearance"
            SettingsPageId.VIDEO_PLAYBACK -> "Video playback"
            SettingsPageId.SUBTITLE_STYLING -> "Subtitle styling"
            else -> "General"
        }
        val control = when {
            setting.default is Enum<*> || setting.serializer.descriptor.kind == SerialKind.ENUM -> "select"
            setting.serializer.descriptor.kind == PrimitiveKind.BOOLEAN -> "switch"
            AppSettings.numericBounds(setting) != null -> "range"
            else -> "text"
        }
        return WebSettingMetadata(title, null, section, order, control)
    }
}
