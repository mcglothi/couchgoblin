package com.edde746.plezy.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

class TvKeyboardStateTest {
    @Test
    fun `typing delete clear shift and symbols`() {
        var state = TvKeyboardState()
        state = state.reduce(TvKeyboardAction.Type("A"))
        state = state.reduce(TvKeyboardAction.Space)
        state = state.reduce(TvKeyboardAction.Type("B"))
        assertEquals("A B", state.text)

        state = state.reduce(TvKeyboardAction.Delete)
        assertEquals("A ", state.text)
        state = state.reduce(TvKeyboardAction.ToggleCaps)
        assertEquals(false, state.caps)
        state = state.reduce(TvKeyboardAction.TogglePage)
        assertEquals(TvKeyboardPage.SYMBOLS, state.page)
        state = state.reduce(TvKeyboardAction.Type("@"))
        assertEquals("A @", state.text)
        assertEquals("", state.reduce(TvKeyboardAction.Clear).text)
    }
}
