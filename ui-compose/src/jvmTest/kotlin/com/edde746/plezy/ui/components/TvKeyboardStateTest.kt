package com.edde746.plezy.ui.components

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TvKeyboardStateTest {
    @Test
    fun `letters digits and spaces`() {
        var state = TvKeyboardState()
        state = state.reduce(TvKeyboardAction.Type("a"))
        state = state.reduce(TvKeyboardAction.Space)
        state = state.reduce(TvKeyboardAction.Type("1"))
        assertEquals("a 1", state.text)
        assertEquals("", state.reduce(TvKeyboardAction.Clear).text)
    }

    @Test
    fun `keyboard rows match qwerty layout`() {
        assertEquals(
            listOf(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
                listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "-"),
                listOf("Caps", "z", "x", "c", "v", "b", "n", "m", "Delete"),
            ),
            keyboardRows(TvKeyboardState()),
        )
    }

    @Test
    fun `keyboard rows wrap at both ends`() {
        val rows = keyboardRows(TvKeyboardState()) + listOf(keyboardActionRow(hasMic = true, hasSystemKeyboard = true, page = TvKeyboardPage.LETTERS))
        rows.forEach { row ->
            assertEquals(row.last(), keyboardWrap(row, row.first(), right = false))
            assertEquals(row.first(), keyboardWrap(row, row.last(), right = true))
        }
    }

    @Test
    fun `letters change case with caps`() {
        assertEquals("q", keyboardRows(TvKeyboardState(caps = false))[1].first())
        assertEquals("Q", keyboardRows(TvKeyboardState(caps = true))[1].first())
    }

    @Test
    fun `symbols toggle swaps letters`() {
        val symbols = TvKeyboardState().reduce(TvKeyboardAction.TogglePage)
        assertEquals(TvKeyboardPage.SYMBOLS, symbols.page)
        assertEquals(listOf(".", ":", "/", "_", "@", "?", "=", "&", "#", "%"), keyboardRows(symbols)[1])
        assertEquals("ABC", keyboardActionRow(hasMic = true, hasSystemKeyboard = true, page = symbols.page).first())
    }

    @Test
    fun `secret field hides microphone`() {
        assertFalse(canUseVoiceInput(secret = true, available = true))
        assertFalse(keyboardHasMic(secret = true, available = true))
        assertFalse(keyboardActionRow(hasMic = keyboardHasMic(secret = true, available = true), hasSystemKeyboard = true, page = TvKeyboardPage.LETTERS).contains("Mic"))
        assertTrue(canUseVoiceInput(secret = false, available = true))
    }

    @Test
    fun `secret values stay redacted`() {
        val state = TvKeyboardState("secret value")
        assertFalse(state.toString().contains("secret value"))
        assertFalse(TvKeyboardAction.Type("secret value").toString().contains("secret value"))
    }

    @Test
    fun `enter opens entry dialog when readonly`() {
        assertTrue(tvTextEntryOpenKey(Key.Enter, readOnly = true))
        assertFalse(tvTextEntryOpenKey(Key.Enter, readOnly = false))
    }
}
