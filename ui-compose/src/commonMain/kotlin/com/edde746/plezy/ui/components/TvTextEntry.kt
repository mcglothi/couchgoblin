package com.edde746.plezy.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.settings.TvKeyboardMode
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import com.edde746.plezy.ui.focus.KeyboardOnSelect
import com.edde746.plezy.ui.theme.LocalAppearance

/** Whether a TV text field should use the built-in keyboard rather than the platform IME. */
@Composable
fun usesInAppTvKeyboard(): Boolean = LocalAppearance.current.tv && LocalAppearance.current.tvKeyboard == TvKeyboardMode.IN_APP

/** Adds the built-in keyboard opener to a field. */
@Composable
fun tvTextEntryModifier(keyboard: KeyboardOnSelect, onOpen: () -> Unit): Modifier = if (!usesInAppTvKeyboard()) Modifier else Modifier.onPreviewKeyEvent { event ->
    val opensEntry = tvTextEntryOpenKey(event.key, keyboard.readOnly)
    if (event.type == KeyEventType.KeyDown && opensEntry) {
        onOpen()
        true
    } else {
        false
    }
}

internal fun tvTextEntryOpenKey(key: Key, readOnly: Boolean): Boolean =
    key == Key.DirectionCenter || key == Key.ButtonA || ((key == Key.Enter || key == Key.NumPadEnter) && readOnly)

internal fun canUseVoiceInput(secret: Boolean, available: Boolean): Boolean = !secret && available

/** The reusable bottom-docked TV entry surface used by setup forms and settings text rows. */
@Composable
fun TvTextEntryDialog(
    open: Boolean,
    onDismiss: () -> Unit,
    title: String,
    text: String,
    onText: (String) -> Unit,
    onDone: () -> Unit,
    secret: Boolean = false,
    onUseSystemKeyboard: (suspend () -> Unit)? = null,
) {
    var runDoneAfterDismiss by remember { mutableStateOf(false) }
    var openSystemKeyboardAfterDismiss by remember { mutableStateOf(false) }
    LaunchedEffect(open, runDoneAfterDismiss, openSystemKeyboardAfterDismiss) {
        if (!open && runDoneAfterDismiss) {
            runDoneAfterDismiss = false
            withFrameNanos { }
            onDone()
        }
        if (!open && openSystemKeyboardAfterDismiss) {
            openSystemKeyboardAfterDismiss = false
            withFrameNanos { }
            onUseSystemKeyboard?.invoke()
        }
    }
    if (!open || !usesInAppTvKeyboard()) return
    val platform = LocalPlezyPlatform.current
    val initialFocus = remember { FocusRequester() }
    ModalOverlay(title, onDismiss, initialFocus = initialFocus, tvBottomDocked = true) {
        Text(
            if (secret) "•".repeat(text.length) else text.ifEmpty { " " },
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        )
        TvKeyboard(
            state = TvKeyboardState(text),
            onStateChange = { onText(it.text) },
            onDone = { runDoneAfterDismiss = true; onDismiss() },
            secret = secret,
            onMic = if (canUseVoiceInput(secret, platform.voiceInputAvailable)) ({ platform.startVoiceInput(onText) }) else null,
            onUseSystemKeyboard = onUseSystemKeyboard?.let {
                {
                    openSystemKeyboardAfterDismiss = true
                    onDismiss()
                }
            },
            initialFocus = initialFocus,
        )
    }
}
