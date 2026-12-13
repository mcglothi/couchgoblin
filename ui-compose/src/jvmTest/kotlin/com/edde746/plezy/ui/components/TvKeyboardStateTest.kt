package com.edde746.plezy.ui.components

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    @Test
    fun `secrets are redacted in text`() {
        val state = TvKeyboardState("secret value")
        assertFalse(state.toString().contains("secret value"))
        assertFalse(TvKeyboardAction.Type("secret value").toString().contains("secret value"))
    }

    @Test
    fun `letters use lowercase labels when caps off`() {
        assertEquals("a", keyboardKeys(TvKeyboardState(caps = false)).first())
    }

    @Test
    fun `right from grid consumes only when focus moves`() {
        assertTrue(consumeGridRight { true })
        assertFalse(consumeGridRight { false })
        assertFalse(consumeGridRight(null))
    }

    @Test
    fun `secret never enables voice`() {
        assertFalse(canUseVoiceInput(secret = true, available = true))
        assertTrue(canUseVoiceInput(secret = false, available = true))
    }

    @Test
    fun `enter opens entry dialog when readonly`() {
        assertTrue(tvTextEntryOpenKey(Key.Enter, readOnly = true))
        assertFalse(tvTextEntryOpenKey(Key.Enter, readOnly = false))
    }
}
