package com.edde746.plezy.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.presentation.browse.BulkSelection
import com.edde746.plezy.presentation.browse.MediaCardUi
import com.edde746.plezy.presentation.browse.PlaceholderKind
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.ui.TvFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class BulkSelectionTvTest {
    @Test fun menuAndRemoteOkSelectWithoutOpeningThePosterAndKeepFocus() = runComposeUiTest {
        val item = MediaItem("one", BackendKind.PLEX, MediaKind.MOVIE, serverId = "plex")
        val card = MediaCardUi(item.globalKey, "First", caption = null, shape = CardShape.POSTER, placeholder = PlaceholderKind.MOVIE, artwork = null)
        var selection by mutableStateOf(BulkSelection())
        var opened = 0
        setContent {
            TvFrame {
                CompositionLocalProvider(LocalBulkSelection provides BulkSelectionUi(selection, listOf(item)) { selection = it }) {
                    MediaGrid(1, { card }, CardShape.POSTER, PaddingValues(16.dp), onClick = { opened++ })
                }
            }
        }
        onNodeWithContentDescription("First").requestFocus()
        // The desktop context-menu gesture follows the same menuGestures path as Android's Menu key.
        onRoot().performKeyInput { keyDown(Key.ShiftLeft); pressKey(Key.F10); keyUp(Key.ShiftLeft) }
        runOnIdle { assertEquals(setOf(item.globalKey), selection.items.keys) }
        onNodeWithContentDescription("First").assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        runOnIdle { assertTrue(selection.active); assertTrue(selection.items.isEmpty()); assertEquals(0, opened) }
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        runOnIdle { assertEquals(1, selection.items.size); assertEquals(0, opened) }
        onNodeWithContentDescription("First").assertIsFocused()
    }

    @Test fun upReachesActionsEvenWithNoCheckedItemsAndDownReturnsToTheGrid() = runComposeUiTest {
        val item = MediaItem("one", BackendKind.PLEX, MediaKind.MOVIE, serverId = "plex")
        val card = MediaCardUi(item.globalKey, "First", caption = null, shape = CardShape.POSTER, placeholder = PlaceholderKind.MOVIE, artwork = null)
        val actions = FocusRequester()
        var origin: FocusRequester? = null
        val selection = BulkSelection(active = true)
        setContent {
            TvFrame {
                Column {
                    PlezyButton("Select all loaded", {}, Modifier.focusRequester(actions).focusProperties { down = origin ?: FocusRequester.Default })
                    CompositionLocalProvider(LocalBulkSelection provides BulkSelectionUi(selection, listOf(item), actions, { origin = it }) {}) {
                        MediaGrid(1, { card }, CardShape.POSTER, PaddingValues(16.dp), onClick = {})
                    }
                }
            }
        }
        onNodeWithContentDescription("First").requestFocus()
        onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithText("Select all loaded").assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithContentDescription("First").assertIsFocused()
    }

    @Test fun pointerLongClickEntersSelectionAndClickToggles() = runComposeUiTest {
        val item = MediaItem("one", BackendKind.PLEX, MediaKind.MOVIE, serverId = "plex")
        val card = MediaCardUi(item.globalKey, "First", caption = null, shape = CardShape.POSTER, placeholder = PlaceholderKind.MOVIE, artwork = null)
        var selection by mutableStateOf(BulkSelection())
        var opened = 0
        setContent {
            TvFrame {
                CompositionLocalProvider(LocalBulkSelection provides BulkSelectionUi(selection, listOf(item)) { selection = it }) {
                    MediaGrid(1, { card }, CardShape.POSTER, PaddingValues(16.dp), onClick = { opened++ })
                }
            }
        }
        onNodeWithContentDescription("First").performSemanticsAction(SemanticsActions.OnLongClick)
        runOnIdle { assertEquals(1, selection.items.size) }
        onNodeWithContentDescription("First").performClick()
        runOnIdle { assertTrue(selection.items.isEmpty()); assertEquals(0, opened) }
    }
}
