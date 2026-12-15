package com.edde746.plezy.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.edde746.plezy.presentation.theme.AppTheme
import com.edde746.plezy.presentation.theme.Palette
import com.edde746.plezy.settings.ThemeMode
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Secondary text reads at least 4.5:1 wherever it is drawn in every built-in theme: the theme's muted colour and the
 * muted level of the content colour (also a played queue row's title and a past airing's), on the background, the
 * surface (cards, sheets) and the raised fills (grouped rows, chips, menus, guide cells), and on TV on a focused control's fill;
 * and a text field's outline stands out at least 3:1 from the background and the surface.
 */
class MutedTextContrastTest {
    @Test
    fun secondaryTextReadsOnEveryFillInEveryBuiltInTheme() {
        for (mode in ThemeMode.entries.filter { it != ThemeMode.SYSTEM && it != ThemeMode.CUSTOM }) {
            for (tv in listOf(false, true)) {
                val colors = PlezyColorSet(assertNotNull(AppTheme.resolve(mode, null, unlocked = true, tv = tv).palette, "$mode"))
                val fills = mapOf(
                    "background" to colors.background,
                    "surface" to colors.surface,
                    "raised fill" to colors.surfaceHigh,
                    "highest fill" to colors.surfaceHighest,
                )
                for ((name, fill) in fills) {
                    assertReads(colors.textMuted, fill, "$mode: the muted colour on the $name")
                    assertReads(colors.muted(colors.text), fill, "$mode: muted content on the $name")
                }
                val focused = colors.focusFill(tv)
                assertReads(colors.muted(colors.onFocusFill(tv)), focused, "$mode: muted content on a focused control (tv $tv)")
            }
        }
    }

    /** Fork: test the actual composited text, including TV focus and tinted buttons, in every featured scheme. */
    @Test
    fun featuredSchemesKeepPanelAndFocusTextLegible() {
        for (scheme in com.edde746.plezy.presentation.theme.base16.Base16Bundled.schemes.filter {
            it.id in com.edde746.plezy.presentation.theme.base16.Base16Defaults.featuredIds
        }) {
            val tokens = com.edde746.plezy.presentation.theme.base16.Base16Tokens.of(scheme)
            val colors = PlezyColorSet(tokens.toPalette(), tokens)
            for ((name, fill) in mapOf("page" to colors.background, "panel" to colors.panel,
                "panel2" to colors.panel2, "raise" to colors.raise, "focus" to colors.focusRaise,
                "selected" to colors.accentRest, "primary" to colors.primaryRest)) {
                assertReads(colors.text, fill, "${scheme.id} text on $name")
                for (ink in listOf(colors.accentText, colors.warning, colors.error, colors.success)) {
                    assertReads(ink, fill, "${scheme.id} semantic label on $name")
                }
                assertReads(colors.textMuted, fill, "${scheme.id} secondary on $name")
                assertReads(colors.muted(colors.text), fill, "${scheme.id} muted content on $name")
            }
            assertReads(colors.onAccent, colors.accent, "${scheme.id} accent label")
        }
    }

    @Test
    fun textFieldOutlinesStandOutFromTheBackgroundAndSurfaceInEveryBuiltInTheme() {
        for (mode in ThemeMode.entries.filter { it != ThemeMode.SYSTEM && it != ThemeMode.CUSTOM }) {
            val colors = PlezyColorSet(assertNotNull(AppTheme.resolve(mode, null, unlocked = true, tv = false).palette, "$mode"))
            assertReads(colors.fieldBorder, colors.background, "$mode: a field's outline on the background", 3.0)
            assertReads(colors.fieldBorder, colors.surface, "$mode: a field's outline on the surface", 3.0)
        }
    }

    private fun assertReads(text: Color, fill: Color, what: String, minimum: Double = 4.5) {
        val ratio = Palette.contrastRatio(text.compositeOver(fill).argb, fill.argb)
        assertTrue(ratio >= minimum, "$what: $ratio:1")
    }

    private val Color.argb: Long get() = toArgb().toLong() and 0xFFFFFFFF
}
