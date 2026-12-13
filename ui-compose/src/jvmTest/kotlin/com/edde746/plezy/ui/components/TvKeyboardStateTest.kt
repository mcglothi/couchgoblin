package com.edde746.plezy.ui.components

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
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
                listOf(".", "@", "_", "/", ":", "\$", "#", "%", "&", "!"),
                listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "-"),
                listOf("Shift", "z", "x", "c", "v", "b", "n", "m", "Delete"),
            ),
            keyboardRows(TvKeyboardState()),
        )
    }

    @Test
    fun `keyboard rows wrap at both ends`() {
        listOf(TvKeyboardPage.LETTERS, TvKeyboardPage.SYMBOLS).forEach { page ->
            val rows = keyboardRows(TvKeyboardState(page = page)) + listOf(keyboardActionRow(hasMic = true, hasSystemKeyboard = true, page = page))
            rows.forEach { row ->
                assertEquals(row.last(), keyboardWrap(row, row.first(), right = false))
                assertEquals(row.first(), keyboardWrap(row, row.last(), right = true))
            }
        }
    }

    @Test
    fun `shift changes letter labels`() {
        assertEquals("q", keyboardRows(TvKeyboardState())[2].first())
        assertEquals("Q", keyboardRows(TvKeyboardState(shift = TvKeyboardShift.SHIFT))[2].first())
        assertEquals("Q", keyboardRows(TvKeyboardState(shift = TvKeyboardShift.CAPS_LOCK))[2].first())
    }

    @Test
    fun `symbols toggle swaps letters`() {
        val symbols = TvKeyboardState().reduce(TvKeyboardAction.TogglePage)
        assertEquals(TvKeyboardPage.SYMBOLS, symbols.page)
        assertEquals(
            listOf(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
                listOf("(", ")", "[", "]", "{", "}", "+", "=", "?", "~"),
                listOf("*", "'", "\"", ",", ";", "|", "\\", "`", "^", "<"),
                listOf(">", "-", "€", "£", "¥", "§", "©", "®", "±", "×"),
                listOf("÷", "°", "•", "…", "«", "»", "¿", "¡", "¬", "Delete"),
            ),
            keyboardRows(symbols),
        )
        assertEquals("ABC", keyboardActionRow(hasMic = true, hasSystemKeyboard = true, page = symbols.page).first())
    }

    @Test
    fun `shift is one shot`() {
        val shifted = TvKeyboardState().reduce(TvKeyboardAction.ToggleShift)
        val typed = shifted.reduce(TvKeyboardAction.Type("Q"))
        assertEquals("Q", typed.text)
        assertEquals(TvKeyboardShift.OFF, typed.shift)
    }

    @Test
    fun `caps lock persists until turned off`() {
        val caps = TvKeyboardState().reduce(TvKeyboardAction.ToggleShift).reduce(TvKeyboardAction.ToggleShift)
        val typed = caps.reduce(TvKeyboardAction.Type("Q")).reduce(TvKeyboardAction.Type("W"))
        assertEquals("QW", typed.text)
        assertEquals(TvKeyboardShift.CAPS_LOCK, typed.shift)
        assertEquals(TvKeyboardShift.OFF, typed.reduce(TvKeyboardAction.ToggleShift).shift)
    }

    @Test
    fun `symbols leave one shot shift on`() {
        val shifted = TvKeyboardState().reduce(TvKeyboardAction.ToggleShift)
        assertEquals(TvKeyboardShift.SHIFT, shifted.reduce(TvKeyboardAction.Type(".")).shift)
        assertEquals(TvKeyboardShift.SHIFT, shifted.reduce(TvKeyboardAction.Type("1")).shift)
    }

    @Test
    fun `hardware typing leaves shift unchanged`() {
        val shifted = TvKeyboardState().reduce(TvKeyboardAction.ToggleShift)
        val typed = shifted.reduce(TvKeyboardAction.HardwareType("q"))
        assertEquals("q", typed.text)
        assertEquals(TvKeyboardShift.SHIFT, typed.shift)
    }

    @Test
    fun `requester slots keep action row stable`() {
        val lettersActionRow = keyboardRows(TvKeyboardState()).size
        val symbolsActionRow = keyboardRows(TvKeyboardState(page = TvKeyboardPage.SYMBOLS)).size
        assertEquals(5, lettersActionRow)
        assertEquals(lettersActionRow, symbolsActionRow)
        assertEquals(
            keyboardRequesterSlot(lettersActionRow, 0),
            keyboardRequesterSlot(symbolsActionRow, 0),
        )
        assertEquals(50, keyboardRequesterSlot(5, 0))
        assertEquals(59, keyboardRequesterSlot(5, 9))
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun `back press runs once`() {
        val press = BackPress()
        var calls = 0
        assertTrue(press.handle(KeyEvent(Key.Back, KeyEventType.KeyDown)) { calls++ })
        press.end()
        assertTrue(press.handle(KeyEvent(Key.Back, KeyEventType.KeyUp)) { calls++ })
        assertEquals(0, calls)
        assertTrue(press.handle(KeyEvent(Key.Back, KeyEventType.KeyDown)) { calls++ })
        assertTrue(press.handle(KeyEvent(Key.Back, KeyEventType.KeyUp)) { calls++ })
        assertEquals(1, calls)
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
