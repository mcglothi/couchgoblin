package com.edde746.plezy.ui.arr

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.adaptive.AdaptiveLayout
import com.edde746.plezy.ui.components.OverlayHostBox
import com.edde746.plezy.ui.focus.LocalKeyboardWaitsForSelect
import com.edde746.plezy.ui.focus.arrowKeyFocus
import com.edde746.plezy.ui.theme.PlezyTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fork: API keys stay in password controls and TV typing waits for Select. */
@OptIn(ExperimentalTestApi::class)
class ArrConnectDialogTest {
    @Test
    fun `tv connection keeps the api key private and waits for select`(): Unit = runComposeUiTest {
        var saved: Pair<String, String>? = null
        setContent {
            PlezyTheme {
                CompositionLocalProvider(LocalKeyboardWaitsForSelect provides true) {
                    AdaptiveLayout(formFactor = FormFactor.TV) {
                        Box(Modifier.size(960.dp, 540.dp).arrowKeyFocus()) {
                            OverlayHostBox { ArrConnectDialog(ArrService.RADARR, { url, key -> saved = url to key }, {}) }
                        }
                    }
                }
            }
        }
        val field = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        onAllNodes(field).onFirst().assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        onAllNodes(field).onFirst().performTextInput("https://radarr.example/base")
        onNodeWithText(T.common.save).performClick()
        val password = onAllNodes(field).onFirst()
        password.assertIsFocused()
        password.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        password.assert(SemanticsMatcher.expectValue(SemanticsProperties.IsEditable, false))
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        password.performTextInput("test-api-key")
        password.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CopyText))
        password.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CutText))
        onNodeWithText(T.common.save).performClick()
        assertEquals("https://radarr.example/base" to "test-api-key", saved)
    }
}
