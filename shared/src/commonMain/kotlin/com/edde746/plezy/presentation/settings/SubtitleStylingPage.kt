package com.edde746.plezy.presentation.settings

import com.edde746.plezy.data.settings.DeviceSetting
import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.SubAssOverride
import com.edde746.plezy.settings.SubtitleRenderResolution
import com.edde746.plezy.strings.T
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * Settings → Video Playback → Subtitle Styling: Text (ASS override, render resolution on Apple and Android, font
 * where the device lists its fonts ([fontsOffered]: the Font page, [SubtitleFontPage]), size, colour, position,
 * margins, bold, italic), Border and Background.
 */
internal class SubtitleStylingPage(
    settings: DeviceSettingsRepository,
    private val facts: StateFlow<SettingsFacts>,
    private val fontsOffered: Boolean,
    parentScope: CoroutineScope,
) : RowPageStore(settings, parentScope, { T.screens.subtitleStyling }) {
    init {
        follow(facts) {}
        start(
            listOf(
                AppSettings.subAssOverride, AppSettings.subtitleRenderResolution, AppSettings.subtitleFontSize,
                AppSettings.subtitleTextColor, AppSettings.subtitlePosition, AppSettings.subtitleUseMargins,
                AppSettings.subtitleBold, AppSettings.subtitleItalic, AppSettings.subtitleBorderSize, AppSettings.subtitleBorderColor,
                AppSettings.subtitleBackgroundOpacity, AppSettings.subtitleBackgroundColor, AppSettings.subtitleFont,
            ),
        )
    }

    override fun build(rows: Rows): List<SettingsGroup> {
        val facts = facts.value
        val resolutions = when {
            facts.ios || facts.macos -> listOf(SubtitleRenderResolution.SCREEN, SubtitleRenderResolution.VIDEO)
            facts.android -> SubtitleRenderResolution.entries - SubtitleRenderResolution.VIDEO
            else -> emptyList()
        }
        val text = listOfNotNull(
            rows.choice(ASS_OVERRIDE, AppSettings.subAssOverride, T.subtitlingStyling.assOverride, choices(SubAssOverride.entries, ::overrideLabel), SettingIcon.SUBTITLES),
            if (resolutions.isEmpty()) {
                null
            } else {
                rows.choice(
                    RENDER_RESOLUTION, AppSettings.subtitleRenderResolution, T.subtitlingStyling.renderResolution,
                    choices(resolutions, ::resolutionLabel), SettingIcon.ASPECT,
                )
            },
            if (fontsOffered) {
                rows.page(
                    FONT, T.subtitlingStyling.font, null, SettingIcon.FONT_FAMILY, SettingsPageId.SUBTITLE_FONT,
                    valueLabel = value(AppSettings.subtitleFont) ?: T.subtitlingStyling.fontDefault, valueBeside = true,
                )
            } else {
                null
            },
            // Fork: sliders with a live picture above them, in words the viewer reads (not mpv's units).
            slider(rows, FONT_SIZE, AppSettings.subtitleFontSize, T.subtitlingStyling.fontSize, 10, 80, 2, { "${(it * 100 + 19) / 38}%" }, T.subtitlingStyling.smaller, T.subtitlingStyling.larger, SettingIcon.FONT),
            rows.color(TEXT_COLOR, AppSettings.subtitleTextColor, T.subtitlingStyling.textColor, SettingIcon.COLOR),
            slider(rows, POSITION, AppSettings.subtitlePosition, T.subtitlingStyling.position, 0, 150, 5, ::positionLabel, T.subtitlingStyling.positionTop, T.subtitlingStyling.positionLower, SettingIcon.POSITION),
            rows.toggle(USE_MARGINS, AppSettings.subtitleUseMargins, T.subtitlingStyling.useMargins, T.subtitlingStyling.useMarginsDescription, SettingIcon.POSITION),
            rows.toggle(BOLD, AppSettings.subtitleBold, T.subtitlingStyling.bold, null, SettingIcon.BOLD),
            rows.toggle(ITALIC, AppSettings.subtitleItalic, T.subtitlingStyling.italic, null, SettingIcon.ITALIC),
        )
        val border = listOf(
            slider(rows, BORDER_SIZE, AppSettings.subtitleBorderSize, T.subtitlingStyling.borderSize, 0, 5, 1, { if (it == 0) T.subtitlingStyling.borderNone else T.subtitlingStyling.borderPx(it.toString()) }, T.subtitlingStyling.borderNone, T.subtitlingStyling.thicker, SettingIcon.BORDER),
            rows.color(BORDER_COLOR, AppSettings.subtitleBorderColor, T.subtitlingStyling.borderColor, SettingIcon.COLOR),
        )
        val background = listOf(
            slider(rows, BACKGROUND_OPACITY, AppSettings.subtitleBackgroundOpacity, T.subtitlingStyling.backgroundOpacity, 0, 100, 5, { if (it == 0) T.subtitlingStyling.backgroundOff else "$it%" }, T.subtitlingStyling.backgroundOff, T.subtitlingStyling.solid, SettingIcon.OPACITY),
            rows.color(BACKGROUND_COLOR, AppSettings.subtitleBackgroundColor, T.subtitlingStyling.backgroundColor, SettingIcon.COLOR),
        )
        return listOf(
            SettingsGroup("text", T.subtitlingStyling.text, text),
            SettingsGroup("border", T.subtitlingStyling.border, border),
            SettingsGroup("background", T.subtitlingStyling.background, background),
        )
    }

    private fun slider(rows: Rows, id: String, setting: com.edde746.plezy.data.settings.DeviceSetting<Int>, title: String, min: Int, max: Int, step: Int, label: (Int) -> String, start: String, end: String, icon: SettingIcon): SettingRow {
        val now = value(setting)
        return rows.slider(id, title, now.toDouble(), min.toDouble(), max.toDouble(), (max - min) / step - 1, label(now), start, end, icon) {
            write(setting, (kotlin.math.round((it - min) / step) * step + min).toInt().coerceIn(min, max))
        }
    }

    companion object {
        const val ASS_OVERRIDE = "sub_ass_override"
        const val FONT = "subtitle_font"
        const val RENDER_RESOLUTION = "subtitle_render_resolution"
        const val FONT_SIZE = "subtitle_font_size"
        const val TEXT_COLOR = "subtitle_text_color"
        const val POSITION = "subtitle_position"
        const val USE_MARGINS = "subtitle_use_margins"
        const val BOLD = "subtitle_bold"
        const val ITALIC = "subtitle_italic"
        const val BORDER_SIZE = "subtitle_border_size"
        const val BORDER_COLOR = "subtitle_border_color"
        const val BACKGROUND_OPACITY = "subtitle_background_opacity"
        const val BACKGROUND_COLOR = "subtitle_background_color"

        private fun overrideLabel(value: SubAssOverride) = when (value) {
            SubAssOverride.NO -> T.subtitlingStyling.overrideNo
            SubAssOverride.YES -> T.subtitlingStyling.overrideYes
            SubAssOverride.SCALE -> T.subtitlingStyling.overrideScale
            SubAssOverride.FORCE -> T.subtitlingStyling.overrideForce
            SubAssOverride.STRIP -> T.subtitlingStyling.overrideStrip
        }

        private fun resolutionLabel(value: SubtitleRenderResolution) = when (value) {
            SubtitleRenderResolution.SCREEN -> T.subtitlingStyling.renderResolutionScreen
            SubtitleRenderResolution.VIDEO -> T.subtitlingStyling.renderResolutionVideo
            SubtitleRenderResolution.THREE_QUARTER -> "¾"
            SubtitleRenderResolution.HALF -> "½"
            SubtitleRenderResolution.THIRD -> "⅓"
            SubtitleRenderResolution.QUARTER -> "¼"
        }

        /** 0 "Top", 100 "Bottom", else "{n}%". */
        /** Fork: mpv's sub-pos in words: 100 the bottom, 0 the top, above 100 lower than the bottom margin. */
        internal fun positionLabel(value: Int) = when {
            value == 0 -> T.subtitlingStyling.positionTop
            value == 100 -> T.subtitlingStyling.positionBottom
            value > 100 -> T.subtitlingStyling.positionBelow
            value <= 50 -> T.subtitlingStyling.positionUpper
            else -> T.subtitlingStyling.positionRaised
        }
    }
}
