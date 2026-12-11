package com.edde746.plezy.ui.monitoring

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.monitoring.DownloadItem
import com.edde746.plezy.monitoring.MonitorService
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.adaptive.AdaptiveLayout
import com.edde746.plezy.ui.components.OverlayHostBox
import com.edde746.plezy.ui.focus.LocalKeyboardWaitsForSelect
import com.edde746.plezy.ui.focus.arrowKeyFocus
import com.edde746.plezy.ui.theme.PlezyTheme
import kotlin.test.*

/** Fork: the new service editors and download controls work with TV Select and directional focus. */
@OptIn(ExperimentalTestApi::class)
class MonitoringTvTest {
    @Test fun `download cards navigate with D pad and Select pauses resumes without losing focus`(): Unit = runComposeUiTest {
        var item by mutableStateOf(DownloadItem("1", "Episode", .25f, 1048576, "0:02:00", 10485760, false, "4"))
        var otherSelected = false
        setContent {
            PlezyTheme {
                AdaptiveLayout(formFactor = FormFactor.TV) {
                    Column(Modifier.size(960.dp, 540.dp).arrowKeyFocus(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        DownloadItemRow(item, false, onToggle = { item = item.copy(paused = !item.paused) })
                        DownloadItemRow(item.copy(id = "2", name = "Second"), false, onToggle = { otherSelected = true })
                    }
                }
            }
        }
        val first = onNode(hasText("Episode") and hasClickAction())
        first.requestFocus()
        first.assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        assertTrue(item.paused)
        first.assertIsFocused()
        first.assert(hasText(T.monitoring.resume))
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        assertFalse(item.paused)
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        onNode(hasText("Second") and hasClickAction()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        assertTrue(otherSelected)
    }

    @Test fun `API keys stay private and use the TV keyboard on Select`(): Unit = runComposeUiTest {
        var saved: List<String>? = null
        setContent {
            PlezyTheme {
                CompositionLocalProvider(LocalKeyboardWaitsForSelect provides true) {
                    AdaptiveLayout(formFactor = FormFactor.TV) {
                        Box(Modifier.size(960.dp, 540.dp).arrowKeyFocus()) {
                            OverlayHostBox { ServiceConnectDialog(MonitorService.TAUTULLI, { url, key, user, password -> saved = listOf(url, key, user, password) }, {}) }
                        }
                    }
                }
            }
        }
        val editable = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        onAllNodes(editable).onFirst().performTextInput("tautulli.example:8181/proxy")
        onNodeWithText(T.common.save).performClick()
        val password = onAllNodes(editable).onFirst()
        password.assertIsFocused()
        password.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        password.assert(SemanticsMatcher.expectValue(SemanticsProperties.IsEditable, false))
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        password.performTextInput("test-api-key")
        password.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CopyText))
        password.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CutText))
        onNodeWithText(T.common.save).performClick()
        assertEquals(listOf("tautulli.example:8181/proxy", "test-api-key", "", ""), saved)
    }

    @Test fun `Transmission can save a connection without authentication`(): Unit = runComposeUiTest {
        var saved: List<String>? = null
        setContent {
            PlezyTheme {
                AdaptiveLayout(formFactor = FormFactor.TV) {
                    Box(Modifier.size(960.dp, 540.dp).arrowKeyFocus()) {
                        OverlayHostBox { ServiceConnectDialog(MonitorService.TRANSMISSION, { url, key, user, password -> saved = listOf(url, key, user, password) }, {}) }
                    }
                }
            }
        }
        val editable = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        onAllNodes(editable).onFirst().performTextInput("transmission.example:9091")
        onNodeWithText(T.common.save).performClick()
        onNodeWithText(T.monitoring.username).assertExists()
        onNodeWithText(T.common.save).performClick()
        onAllNodes(editable).onFirst().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        onNodeWithText(T.common.save).performClick()
        assertEquals(listOf("transmission.example:9091", "", "", ""), saved)
    }
}
