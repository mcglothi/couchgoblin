package com.edde746.plezy.settings

import com.edde746.plezy.model.FormFactor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TvKeyboardModeTest {
    @Test
    fun `default follows form factor`() {
        assertEquals(TvKeyboardMode.IN_APP, AppSettings.tvKeyboardMode(null, FormFactor.TV))
        assertEquals(TvKeyboardMode.SYSTEM, AppSettings.tvKeyboardMode(null, FormFactor.DESKTOP))
        assertEquals(TvKeyboardMode.SYSTEM, AppSettings.tvKeyboardMode(null, FormFactor.HANDHELD))
    }

    @Test
    fun `stored choice wins over form factor`() {
        assertEquals(TvKeyboardMode.SYSTEM, AppSettings.tvKeyboardMode(TvKeyboardMode.SYSTEM, FormFactor.TV))
    }

    @Test
    fun `setting is in portable registry`() {
        assertTrue(AppSettings.tvKeyboardSize in AppSettings.all)
        assertEquals(TvKeyboardSize.COMPACT, AppSettings.tvKeyboardSize.default)
        assertEquals(SettingPolicy.RESET_AND_EXPORT, AppSettings.tvKeyboardSize.policy)
        assertTrue(AppSettings.tvKeyboard in AppSettings.all)
        assertEquals(SettingPolicy.RESET_AND_EXPORT, AppSettings.tvKeyboard.policy)
    }
}
