package com.edde746.plezy.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.ui.adaptive.AdaptiveLayout
import com.edde746.plezy.ui.focus.FocusVisibility
import com.edde746.plezy.ui.focus.LocalFocusVisibility
import com.edde746.plezy.ui.theme.PlezyTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Fork: TV content retains the theme text colour while focus raises the fill and adds its accent ring.
 */
@OptIn(ExperimentalTestApi::class)
class FocusFadeTest {
    @Test
    fun tvContentStaysLegibleWhileTheRaisedFillAnimates() = runComposeUiTest {
        var content = Color.Unspecified
        lateinit var requester: FocusRequester
        setContent {
            PlezyTheme {
                CompositionLocalProvider(LocalFocusVisibility provides FocusVisibility(true)) {
                    AdaptiveLayout(FormFactor.TV) {
                        requester = remember { FocusRequester() }
                        PlezySurface({}, Modifier.size(48.dp).focusRequester(requester)) {
                            val color = LocalContentColor.current
                            SideEffect { content = color }
                            Box(Modifier.size(8.dp))
                        }
                    }
                }
            }
        }
        waitForIdle()
        val rest = content
        mainClock.autoAdvance = false
        runOnIdle { requester.requestFocus() }
        mainClock.advanceTimeBy(64)
        val midway = content
        mainClock.autoAdvance = true
        waitForIdle()
        val focused = content
        assertEquals(rest, midway, "TV content retains its text colour during focus")
        assertEquals(rest, focused, "TV focus uses a raised fill and accent ring")
        assertEquals(focused, content)
    }
}
