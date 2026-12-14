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
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import com.edde746.plezy.ui.app.LaunchFocusTest.TestPlatform
import com.edde746.plezy.ui.TvFrame
import com.edde746.plezy.ui.focus.FocusInto
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class TvTextEntryDismissTest {
    @Test
    fun escapeClosesKeyboardAndRestoresOpener() = checkDismiss(Key.Escape)

    @Test
    fun backClosesKeyboardAndRestoresOpener() = checkDismiss(Key.Back)

    private fun checkDismiss(key: Key) = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalPlezyPlatform provides TestPlatform(FormFactor.TV)) { TvFrame {
                var open by remember { mutableStateOf(false) }
                val opener = remember { FocusRequester() }
                PlezyButton("Edit", { open = true }, Modifier.focusRequester(opener))
                FocusInto(opener, Unit)
                TvTextEntryDialog(open, { open = false }, "Entry", "", {})
            } }
        }
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        onNodeWithText("Done").assertExists()
        onRoot().performKeyInput { pressKey(key) }
        onNodeWithText("Done").assertDoesNotExist()
        onNodeWithText("Edit").assertIsFocused()
    }

    @Test
    fun doneClosesKeyboard() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalPlezyPlatform provides TestPlatform(FormFactor.TV)) { TvFrame {
                var open by remember { mutableStateOf(true) }
                TvTextEntryDialog(open, { open = false }, "Entry", "", {})
            } }
        }
        onNodeWithText("Done").performClick()
        waitForIdle()
        onNodeWithText("Done").assertDoesNotExist()
    }
}
