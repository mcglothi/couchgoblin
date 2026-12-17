package com.edde746.plezy.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import com.edde746.plezy.ui.app.LaunchFocusTest.TestPlatform
import com.edde746.plezy.ui.TvFrame
import dev.edde746.focus.FocusInto
import com.edde746.plezy.presentation.theme.AppearanceSettings
import com.edde746.plezy.settings.TvKeyboardSize
import androidx.compose.foundation.text.input.TextFieldState
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fork: opening the in-app keyboard puts the D-pad on its keys, so Select types and arrows move between keys. */
@OptIn(ExperimentalTestApi::class)
class TvTextEntryFocusTest {
    @Test
    fun compactKeyboardTakesDpadFocus() = check(TvKeyboardSize.COMPACT)

    @Test
    fun standardKeyboardTakesDpadFocus() = check(TvKeyboardSize.STANDARD)

    @Test
    fun largeKeyboardTakesDpadFocus() = check(TvKeyboardSize.LARGE)

    private fun check(size: TvKeyboardSize) = runComposeUiTest {
        var typed = ""
        setContent {
            CompositionLocalProvider(LocalPlezyPlatform provides TestPlatform(FormFactor.TV)) { TvFrame(settings = AppearanceSettings(tvKeyboardSize = size)) {
                var open by remember { mutableStateOf(false) }
                var text by remember { mutableStateOf("") }
                val opener = remember { FocusRequester() }
                PlezyButton("Edit", { open = true }, Modifier.focusRequester(opener))
                FocusInto(opener, Unit)
                TvTextEntryDialog(open, { open = false }, "Entry", text, { text = it; typed = it })
            } }
        }
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        assertEquals("12", typed, "keyboard size $size")
    }

    /** The settings text dialog (Device Name): the keyboard opens over another overlay and must still take focus. */
    @Test
    fun keyboardOverTextFieldDialogTakesDpadFocus() = runComposeUiTest {
        val state = TextFieldState("")
        setContent {
            CompositionLocalProvider(LocalPlezyPlatform provides TestPlatform(FormFactor.TV)) { TvFrame(settings = AppearanceSettings(tvKeyboardSize = TvKeyboardSize.LARGE)) {
                TextFieldDialog("Device Name", state, {}, {}, probe = "test.name")
            } }
        }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        assertEquals("12", state.text.toString())
    }
}
