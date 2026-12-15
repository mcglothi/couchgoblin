package com.edde746.plezy.ui.player

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.input.PlayerCommand
import com.edde746.plezy.input.PlayerMenu
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.cast.CastDeviceKind
import com.edde746.plezy.presentation.player.ContinueOnDevice
import com.edde746.plezy.presentation.player.ContinueOnPrompt
import com.edde746.plezy.presentation.player.ContinueOnPromptKind
import com.edde746.plezy.presentation.player.ContinueOnUiState
import com.edde746.plezy.presentation.player.PlayerOption
import com.edde746.plezy.presentation.player.PlayerOptionId
import com.edde746.plezy.strings.T
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fork: TV D-pad and UI tests for the "Continue on…" player menu option and sheet. */
@OptIn(ExperimentalTestApi::class)
class ContinueOnSheetTest {
    @Test
    fun optionsMenuShowsContinueOnEntryAndOpensItsPage() = runComposeUiTest {
        val commands = mutableListOf<PlayerCommand>()
        val option = PlayerOption(
            id = PlayerOptionId.CONTINUE_ON,
            label = T.player.options.continueOn,
            value = "Living Room",
            adjusted = false,
            page = PlayerMenu.CONTINUE_ON,
            choices = emptyList(),
            on = null,
            toggle = null,
        )
        player(FormFactor.TV, onCommand = { commands += it }) {
            testPlayerState(menu = PlayerMenu.OPTIONS).copy(options = listOf(option))
        }
        onNodeWithText(T.player.options.continueOn).assertExists()
        onNodeWithText("Living Room").assertExists()
        onNodeWithText(T.player.options.continueOn).performClick()
        runOnIdle { assertEquals(listOf<PlayerCommand>(PlayerCommand.OpenMenu(PlayerMenu.CONTINUE_ON)), commands) }
    }

    @Test
    fun deviceListSupportsTvDpadNavigationAndShowsErrors() = runComposeUiTest {
        val commands = mutableListOf<PlayerCommand>()
        val state = mutableStateOf(
            ContinueOnUiState(
                devices = listOf(
                    ContinueOnDevice("tv-1", "Living Room", "Android TV · Paired", CastDeviceKind.TV, paired = true),
                    ContinueOnDevice("tv-2", "Bedroom Shield", "Android TV", CastDeviceKind.TV, paired = false),
                ),
                error = T.player.continueOn.noServerAccess("Living Room"),
            ),
        )
        player(FormFactor.TV, onCommand = { commands += it }) {
            testPlayerState(menu = PlayerMenu.CONTINUE_ON).copy(continueOn = state.value)
        }
        onNodeWithText(T.player.continueOn.noServerAccess("Living Room")).assertExists()
        onNodeWithText("Living Room").assertIsFocused()
        onNodeWithText("Living Room").performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithText("Bedroom Shield").assertIsFocused()
        onNodeWithText("Bedroom Shield").performClick()
        runOnIdle { assertEquals(listOf<PlayerCommand>(PlayerCommand.ContinueOnDevice("tv-2")), commands) }

        // Empty state shows guidance when no LAN peers are found.
        state.value = ContinueOnUiState()
        onNodeWithText(T.player.continueOn.empty).assertExists()
    }

    @Test
    fun credentialPromptSubmitsEnteredTokenAndCancelsCleanly() = runComposeUiTest {
        val commands = mutableListOf<PlayerCommand>()
        val promptState = mutableStateOf(
            ContinueOnUiState(
                prompt = ContinueOnPrompt(
                    deviceId = "tv-2",
                    deviceName = "Bedroom Shield",
                    kind = ContinueOnPromptKind.TOKEN,
                    error = T.player.continueOn.tokenRejected("Bedroom Shield"),
                ),
            ),
        )
        player(FormFactor.DESKTOP, onCommand = { commands += it }) {
            testPlayerState(menu = PlayerMenu.CONTINUE_ON).copy(continueOn = promptState.value)
        }
        onNodeWithText(T.player.continueOn.connectTitle("Bedroom Shield")).assertExists()
        onNodeWithText(T.player.continueOn.tokenRejected("Bedroom Shield")).assertExists()
        onNode(hasSetTextAction()).performTextReplacement("abcd-1234")
        onNodeWithText(T.player.continueOn.connect).performClick()
        onNodeWithText(T.common.cancel).performClick()
        runOnIdle {
            assertEquals(
                listOf<PlayerCommand>(
                    PlayerCommand.SubmitContinueOnCredential("tv-2", "abcd-1234"),
                    PlayerCommand.CancelContinueOnPrompt,
                ),
                commands,
            )
        }
    }
}
