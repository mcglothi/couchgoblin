package com.edde746.plezy.data.settings

/** Device-local layout draft. Presets deliberately exclude playback, sound and library choices. */
data class HomeLayout(
    val posters: Int = 100,
    val landscape: Int = 100,
    val details: Boolean = true,
    val height: Int = 100,
    val shortcuts: Boolean = false,
) {
    companion object {
        val cinema = HomeLayout(120, 115, true, 130)
        val compact = HomeLayout(80, 80, false, 100, true)
    }
}
