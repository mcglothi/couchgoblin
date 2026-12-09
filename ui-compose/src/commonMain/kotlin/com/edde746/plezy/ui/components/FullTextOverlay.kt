package com.edde746.plezy.ui.components

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.asDescription
import kotlinx.coroutines.launch

/**
 * Fork: a description in full ([ModalOverlay]), titled [title], at the user's description text size: the text has
 * focus as it opens, and Up and Down scroll it (a remote's arrows) until it ends, where they move on to Close. Back,
 * Escape and Close run [onDismiss]. Harness names: `fullText`, `fullText.close`.
 */
@Composable
fun FullTextOverlay(title: String?, text: String, onDismiss: () -> Unit) {
    val reader = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 160.dp.toPx() }
    ModalOverlay(title, onDismiss, initialFocus = reader, maxWidth = 960.dp) {
        Text(
            text,
            Modifier
                .weight(1f, fill = false)
                .focusRequester(reader)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> (scroll.value < scroll.maxValue).also { if (it) scope.launch { scroll.animateScrollBy(step) } }
                        Key.DirectionUp -> (scroll.value > 0).also { if (it) scope.launch { scroll.animateScrollBy(-step) } }
                        else -> false
                    }
                }
                .focusable()
                .verticalScroll(scroll)
                .layoutProbe("fullText"),
            style = MaterialTheme.typography.bodyLarge.asDescription(),
        )
        OverlayActions {
            PlezyButton(T.common.close, onDismiss, Modifier.layoutProbe("fullText.close"), style = ButtonStyle.TEXT)
        }
    }
}
