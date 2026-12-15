package com.edde746.plezy.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.input.InputEvent
import com.edde746.plezy.input.PlayerCommand
import com.edde746.plezy.input.PlayerMenu
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.player.PlayerOption
import com.edde746.plezy.presentation.player.PlayerOptionId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Fork: the option is reachable on TV and a wake press cannot operate the player.
@OptIn(ExperimentalTestApi::class)
class AudioOnlyUiTest {
    @Test fun optionAndWakeKey() = runComposeUiTest {
        val commands = mutableListOf<PlayerCommand>()
        val keys = mutableListOf<InputEvent>()
        val option = PlayerOption(PlayerOptionId.AUDIO_ONLY, "Audio only (picture off)", "", false, null, emptyList(), null, PlayerCommand.StartAudioOnly)
        var state by mutableStateOf(testPlayerState(menu = PlayerMenu.OPTIONS).copy(options = listOf(option)))
        player(FormFactor.TV, onCommand = {
            commands += it
            if (it == PlayerCommand.StartAudioOnly) state = state.copy(audioOnly = true, menu = null)
            if (it == PlayerCommand.EndAudioOnly) state = state.copy(audioOnly = false)
        }, onInput = { keys += it; true }) { state }
        onNodeWithText(option.label).assertIsFocused()
        onRoot().performKeyInput { keyDown(Key.DirectionCenter); keyUp(Key.DirectionCenter) }
        onNodeWithText(option.label).assertDoesNotExist()
        waitForIdle()
        keys.clear()
        onRoot().performKeyInput { keyDown(Key.DirectionRight) }
        waitForIdle()
        onRoot().performKeyInput { keyUp(Key.DirectionRight) }
        runOnIdle {
            assertEquals(listOf(PlayerCommand.StartAudioOnly, PlayerCommand.EndAudioOnly), commands)
            assertTrue(keys.none { it is InputEvent.KeyDown || it is InputEvent.KeyUp })
        }
    }
}
