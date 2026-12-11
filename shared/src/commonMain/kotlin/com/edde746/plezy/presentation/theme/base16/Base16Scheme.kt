package com.edde746.plezy.presentation.theme.base16

import kotlinx.serialization.Serializable

/** Fork: One Base16 scheme, with opaque ARGB colours ordered base00 through base0F. */
@Serializable
data class Base16Scheme(val id: String, val name: String, val author: String, val variant: String, val palette: List<Long>) {
    init {
        require(id.matches(Regex("[a-z0-9][a-z0-9-]*")))
        // Upstream Seti UI explicitly has an empty author; preserve the source metadata.
        require(name.isNotBlank())
        require(variant == "dark" || variant == "light")
        require(palette.size == 16 && palette.all { it in 0xFF000000..0xFFFFFFFF })
    }

    val isLight: Boolean get() = variant == "light"
}

/** Fork: Local defaults and gallery ordering, independent of online availability. */
object Base16Defaults {
    // Keep the persisted scheme id for compatibility; only its user-facing name and attribution are rebranded.
    val PLEZY_AMBER = scheme("plezy-amber", "CouchGoblin Amber", "CouchGoblin", "dark", "0d0f13 14171d 1b1f27 2a3142 7d8696 e9ecf1 f2f4f7 ffffff ff6b5e f2994a f2b544 7bd88f 5fd3e0 5ab0ff b18cff e88fb8")
    val DOCKET = scheme("docket", "Docket", "Docket", "dark", "080808 111115 1c1c25 333333 8a8a8a e8e8e8 f2f2f2 ffffff ff4d4f f97316 ffab00 39ff5a 00fff7 2979ff bf5fff ff2d6b")
    val DOCKET_LIGHT = scheme("docket-light", "Docket Light", "Docket", "light", "f7f7f5 efefec e2e2e6 c4c4c8 6b6b72 1a1a1f 111114 000000 d92d3a d9600b b37400 16903a 008a85 1f5fd6 8a3fd1 e0245e")
    val featuredIds = listOf("plezy-amber", "docket", "docket-light", "nord", "gruvbox-dark-medium", "catppuccin-mocha", "dracula", "tokyo-night-dark", "rose-pine", "solarized-light", "github")

    internal fun scheme(id: String, name: String, author: String, variant: String, colors: String) =
        Base16Scheme(id, name, author, variant, colors.split(' ').map { 0xFF000000 or it.toLong(16) })
}

/** Fork: The default scheme for callers that do not need the defaults collection. */
val PLEZY_AMBER: Base16Scheme get() = Base16Defaults.PLEZY_AMBER
