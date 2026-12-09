package com.edde746.plezy.presentation.theme.base16

import com.edde746.plezy.presentation.theme.Palette
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Fork: Parser boundaries and the contrast contract across the entire offline catalog. */
class Base16Test {
    @Test
    fun bundledCatalogIsCompleteAndFeaturedIdsExist() {
        assertEquals(376, Base16Bundled.schemes.size)
        assertEquals(376, Base16Bundled.schemes.distinctBy { it.id }.size)
        assertTrue(Base16Defaults.featuredIds.all { id -> Base16Bundled.schemes.any { it.id == id } })
        assertEquals(Base16Defaults.featuredIds, Base16Gallery.merge(emptyList(), emptyList()).take(11).map { it.id })
    }

    @Test
    fun realNordYamlParsesWithCommentsQuotesAndCrLf() {
        val parsed = Base16Parser.parse(nord.replace("\n", "\r\n"), "nord")
        assertEquals("Nord", parsed.name)
        assertEquals("dark", parsed.variant)
        assertEquals(Base16Bundled.schemes.first { it.id == "nord" }.palette, parsed.palette)
    }

    @Test
    fun legacyYamlInfersVariantAndKeepsHexOpaque() {
        val legacy = nord.replace("system: \"base16\"\n", "").replace("name:", "scheme:")
            .replace("variant: \"dark\"\n", "").replace("palette:\n", "").replace("  base", "base").replace("#2", "2")
        assertEquals("dark", Base16Parser.parse(legacy, "legacy").variant)
    }

    @Test
    fun invalidAndOversizedYamlIsRejected() {
        for (bad in listOf(nord + "author: duplicate\n", nord.replace("base00", "base01"),
            nord.replace("2E3440", "zzzzzz"), nord.replace("system: \"base16\"", "system: base24"),
            nord.replace("  base00: \"#2E3440\"\n", ""), nord + "unknown: value\n", " ".repeat(16385))) {
            assertFailsWith<IllegalArgumentException> { Base16Parser.parse(bad, "invalid") }
        }
    }

    @Test
    fun bundledTokensPreserveTextAndMakeAccentsLegible() {
        val lowText = mutableSetOf<String>()
        val cappedAccent = mutableSetOf<String>()
        for (scheme in Base16Bundled.schemes) {
            val t = Base16Tokens.of(scheme)
            assertEquals(scheme.palette[5], t.text)
            if (Palette.contrastRatio(t.text, t.page) < 4.5) lowText += scheme.id
            if (Palette.contrastRatio(t.accent, t.page) < 3 || Palette.contrastRatio(t.accent, t.panel) < 3) {
                cappedAccent += scheme.id
                assertEquals(Base16Tokens.mix(scheme.palette[14], t.text, .6), t.accent)
            }
            assertEquals(8, t.hues.size)
        }
        assertEquals(setOf("brushtrees", "cupcake", "xcode-dusk"), cappedAccent,
            "Only these schemes exhaust the specified 0.60 adjustment before reaching 3 to 1")
        assertEquals(setOf("brogrammer", "brushtrees-dark", "brushtrees", "cupcake", "eris", "eva-dim", "eva",
            "everforest-dark-medium", "everforest-light-soft", "icy", "lime", "material-lighter", "material-vivid",
            "penumbra-dark", "penumbra-light", "pico", "summercamp", "tarot", "tokyo-night-terminal-dark",
            "tokyo-night-terminal-storm", "vulcan", "windows-10-light", "windows-nt-light"), lowText)

    }

    companion object {
        // Tinted Theming's spec-0.11 base16/nord.yaml, MIT.
        val nord = """
            system: "base16"
            name: "Nord"
            author: "arcticicestudio"
            variant: "dark"
            palette:
              base00: "#2E3440"
              base01: "#3B4252"
              base02: "#434C5E"
              base03: "#4C566A"
              base04: "#D8DEE9"
              base05: "#E5E9F0" # text
              base06: "#ECEFF4"
              base07: "#8FBCBB"
              base08: "#BF616A"
              base09: "#D08770"
              base0A: "#EBCB8B"
              base0B: "#A3BE8C"
              base0C: "#88C0D0"
              base0D: "#81A1C1"
              base0E: "#B48EAD"
              base0F: "#5E81AC"
        """.trimIndent() + "\n"
    }
}
