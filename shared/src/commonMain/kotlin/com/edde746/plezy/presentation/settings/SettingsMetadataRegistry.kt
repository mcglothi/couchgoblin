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
        val copy = tvCopy[key]
        val title = copy?.first ?: key.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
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
        return WebSettingMetadata(title, copy?.second, section, order, control)
    }

    /** Titles and captions are the exact [T] references used by the General TV page's rows. */
    private val tvCopy: Map<String, Pair<String, String?>> get() = mapOf(
        AppSettings.appLocale.key to (T.settings.language to null),
        AppSettings.startupSection.key to (T.settings.startupSection to null),
        AppSettings.requireProfileSelectionOnOpen.key to (T.settings.requireProfileSelectionOnOpen to T.settings.requireProfileSelectionOnOpenDescription),
        AppSettings.forceTvMode.key to (T.settings.forceTvMode to T.settings.forceTvModeDescription),
        AppSettings.startInFullscreen.key to (T.settings.startInFullscreen to T.settings.startInFullscreenDescription),
        AppSettings.remoteControl.key to (T.settings.remoteControl to T.settings.remoteControlDescription),
        AppSettings.webUiEnabled.key to (T.settings.webConfiguration to T.settings.webConfigurationDescription),
        AppSettings.webUiLock.key to (T.settings.webConfigurationLock to null),
        AppSettings.remoteControlPort.key to (T.settings.remoteControlPort to T.settings.remoteControlPortDescription),
        AppSettings.remoteControlName.key to (T.settings.remoteControlName to null),
    )
}
