package com.edde746.plezy.app

import com.edde746.plezy.presentation.theme.Palette
import com.edde746.plezy.presentation.theme.base16.Base16Bundled
import com.edde746.plezy.presentation.theme.base16.Base16Defaults
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

/** A deliberately small, resolved representation of the theme currently painted by the TV UI. */
internal class ThemeControl(private val control: AppControl) {
    private val app get() = control.app

    fun routes() = listOf(
        ControlRoute("GET", "/theme", "The active resolved TV theme as web colour tokens") { ok(theme()) },
    )

    private suspend fun theme(): JsonObject {
        // Appearance is the same resolved state consumed by the Compose UI; do not reconstruct a palette from settings.
        val appearance = app.appearance.value
        val appTheme = appearance.theme
        val palette = appTheme.paletteFor(systemDark = appTheme.dark.isDark)
        val schemeId = app.graph.data.deviceSettings.observe(AppSettings.base16Scheme).first()
        val scheme = (Base16Bundled.schemes + app.graph.data.deviceSettings.observe(AppSettings.base16Installed).first())
            .find { it.id == schemeId } ?: Base16Defaults.PLEZY_AMBER
        val tokens = appTheme.tokens
        return obj(
            "background" to hex(palette.bg),
            "surface" to hex(palette.surface),
            "surfaceVariant" to hex(tokens?.panel2 ?: palette.surface),
            "primary" to hex(palette.accent),
            "accent" to hex(palette.accent),
            "onPrimary" to hex(palette.onAccent),
            "text" to hex(palette.text),
            "onSurface" to hex(palette.text),
            "muted" to hex(palette.textMuted),
            "outline" to hex(palette.outline),
            "error" to hex(tokens?.error ?: 0xFFFF8A7AL),
            "success" to hex(tokens?.success ?: palette.accent),
            "dark" to palette.isDark,
            "mode" to appTheme.mode.name.lowercase(),
            "base16SchemeId" to if (appTheme.tokens != null) scheme.id else null,
            "base16SchemeName" to if (appTheme.tokens != null) scheme.name else null,
            "cornerRadius" to 13,
            "glow" to appearance.cornerGlow,
            "texture" to (appearance.backgroundTexture != "none"),
        )
    }

    private fun hex(color: Long) = "#" + (color and 0xFFFFFFL).toString(16).uppercase().padStart(6, '0')
}
