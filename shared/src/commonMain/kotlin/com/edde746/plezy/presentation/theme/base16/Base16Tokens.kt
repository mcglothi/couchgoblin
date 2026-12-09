package com.edde746.plezy.presentation.theme.base16

import com.edde746.plezy.presentation.theme.Palette
import kotlin.math.roundToLong

/** Fork: Docket's surface and semantic colours derived from a Base16 palette. */
data class Base16Tokens(
    val page: Long, val panel: Long, val panel2: Long, val raise: Long, val line: Long,
    val text: Long, val muted: Long, val dim: Long, val accent: Long, val onAccent: Long,
    val warning: Long, val error: Long, val success: Long, val hues: List<Long>,
) {
    /** Fork: Adapts Base16 to the existing six-slot renderer. */
    fun toPalette(): Palette = Palette(page, panel, (text and 0xFFFFFF) or 0x1F000000, text,
        (text and 0xFFFFFF) or 0xB3000000, accent)

    companion object {
        /** Fork: Mixes RGB channels, retaining opaque alpha. */
        internal fun mix(a: Long, b: Long, amount: Double): Long = listOf(16, 8, 0).fold(0xFF000000L) { out, shift ->
            val x = (a shr shift) and 255
            val y = (b shr shift) and 255
            out or ( (x + (y - x) * amount).roundToLong() shl shift)
        }

        /**
         * Fork: Moves semantic colours toward base05 in 0.05 steps, at most 0.60. Some upstream palettes cannot reach
         * 3 to 1 within that cap (the bundled accent exceptions are brushtrees, cupcake and xcode-dusk).
         */
        fun of(scheme: Base16Scheme, accentOverride: Long? = null): Base16Tokens {
            val p = scheme.palette
            val bg = p[0]
            val fg = p[5]
            val light = scheme.isLight
            val page = if (light) mix(bg, fg, .045) else bg
            val panel = if (light) bg else mix(bg, fg, .04)
            fun legible(color: Long): Long {
                for (step in 0..12) {
                    val candidate = mix(color, fg, step * .05)
                    if (Palette.contrastRatio(candidate, page) >= 3 && Palette.contrastRatio(candidate, panel) >= 3) return candidate
                }
                return mix(color, fg, .6)
            }
            val slot = when (scheme.id) { "plezy-amber" -> 10; "docket", "docket-light" -> 15; else -> 14 }
            val accent = legible(accentOverride ?: p[slot])
            val black = 0xFF080808
            val white = 0xFFFFFFFF
            return Base16Tokens(page, panel, mix(bg, fg, if (light) .03 else .067),
                mix(bg, fg, if (light) .08 else .13), mix(bg, fg, if (light) .14 else .11), fg,
                mix(fg, bg, if (light) .30 else .36), mix(fg, bg, if (light) .50 else .58), accent,
                if (Palette.contrastRatio(accent, black) > Palette.contrastRatio(accent, white)) black else white,
                legible(p[10]), legible(p[8]), legible(p[11]), p.subList(8, 16).toList())
        }
    }
}
