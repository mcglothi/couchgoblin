package com.edde746.plezy.ui.ambient

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.ui.theme.PlezyTheme
import com.edde746.plezy.ui.components.LocalOverlayHost
import com.edde746.plezy.ui.components.LocalInlineOverlay
import com.edde746.plezy.ui.components.ModalOverlay
import com.edde746.plezy.ui.components.OverlayHostBox
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fork: a TV wake press must never click or navigate the browser left underneath the screensaver. */
@OptIn(ExperimentalTestApi::class)
class AmbientScreensaverTest {
    @Test fun wakeConsumesTheWholeSelectPressAndRestoresBrowserFocus() = runComposeUiTest {
        var now = 0L
        var clicks = 0
        mainClock.autoAdvance = false
        setContent {
            PlezyTheme {
                AmbientIdleSurface(5, true, ambient = { Text("Ambient view") }, nowMillis = { now }) {
                    Column {
                        Button({ clicks++ }) { Text("Browse") }
                        Button({ clicks++ }) { Text("Other") }
                    }
                }
            }
        }
        onNodeWithText("Browse").requestFocus()
        mainClock.advanceTimeBy(32)
        now = 300_000
        mainClock.advanceTimeBy(600)
        onNodeWithText("Ambient view").assertIsDisplayed()
        onRoot().performKeyInput { keyDown(Key.Enter) }
        mainClock.advanceTimeBy(32)
        onNodeWithText("Ambient view").assertDoesNotExist()
        onRoot().performKeyInput { keyUp(Key.Enter) }
        onNodeWithText("Browse").assertIsFocused()
        assertEquals(0, clicks)
        onNodeWithText("Browse").performKeyInput { pressKey(Key.Enter) }
        assertEquals(1, clicks)
    }

    @Test fun dockedSettingsDialogsAlsoBlockAmbientUntilTheyClose() = runComposeUiTest {
        var now = 0L
        var open by mutableStateOf(true)
        mainClock.autoAdvance = false
        setContent {
            PlezyTheme {
                OverlayHostBox {
                    val host = LocalOverlayHost.current
                    AmbientIdleSurface(5, host?.blocksAmbient != true,
                        ambient = { Text("Ambient view") }, nowMillis = { now }) {
                        if (open) CompositionLocalProvider(LocalInlineOverlay provides true) {
                            ModalOverlay("Editor", { open = false }) {
                                Button({ open = false }) { Text("Close") }
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(32)
        now = 300_000
        mainClock.advanceTimeBy(600)
        onNodeWithText("Ambient view").assertDoesNotExist()
        open = false
        mainClock.advanceTimeBy(600)
        onNodeWithText("Ambient view").assertDoesNotExist()
        now = 600_000
        mainClock.advanceTimeBy(600)
        onNodeWithText("Ambient view").assertIsDisplayed()
    }

    @Test fun dialogOrPlaybackGateResetsTheIdlePeriodAndTurningOffDismisses() = runComposeUiTest {
        var now = 0L
        var eligible by mutableStateOf(true)
        var minutes by mutableIntStateOf(5)
        mainClock.autoAdvance = false
        setContent {
            PlezyTheme {
                AmbientIdleSurface(minutes, eligible, ambient = { Text("Ambient view") }, nowMillis = { now }) {
                    Button({}) { Text("Browse") }
                }
            }
        }
        mainClock.advanceTimeBy(32)
        now = 300_000
        eligible = false
        mainClock.advanceTimeBy(600)
        onNodeWithText("Ambient view").assertDoesNotExist()
        now = 600_000
        eligible = true
        mainClock.advanceTimeBy(600)
        onNodeWithText("Ambient view").assertDoesNotExist()
        now = 900_000
        mainClock.advanceTimeBy(600)
        onNodeWithText("Ambient view").assertIsDisplayed()
        minutes = 0
        mainClock.advanceTimeBy(32)
        onNodeWithText("Ambient view").assertDoesNotExist()
    }
}
