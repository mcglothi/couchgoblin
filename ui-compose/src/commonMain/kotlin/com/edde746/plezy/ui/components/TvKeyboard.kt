package com.edde746.plezy.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.input.KeySource
import com.edde746.plezy.ui.player.inputSource
import com.edde746.plezy.ui.theme.PlezyColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text

/** The two pages available from the TV keyboard. */
enum class TvKeyboardPage { LETTERS, SYMBOLS }

/** Remembers the selected key while the keyboard stays composed, for right-pane return navigation. */
@Stable
class TvKeyboardFocus internal constructor() {
    private var lastFocused: FocusRequester? = null

    internal fun remember(requester: FocusRequester) {
        lastFocused = requester
    }

    fun requestFocus(): Boolean = lastFocused?.requestFocus() == true
}

@Composable
fun rememberTvKeyboardFocus(): TvKeyboardFocus = remember { TvKeyboardFocus() }

/** A deliberately small reducer so hardware, remote and Compose tests share text-entry behaviour. */
data class TvKeyboardState(
    val text: String = "",
    val page: TvKeyboardPage = TvKeyboardPage.LETTERS,
    val caps: Boolean = true,
) {
    fun reduce(action: TvKeyboardAction): TvKeyboardState = when (action) {
        is TvKeyboardAction.Type -> copy(text = text + action.value)
        TvKeyboardAction.Space -> copy(text = text + " ")
        TvKeyboardAction.Delete -> copy(text = text.dropLast(1))
        TvKeyboardAction.Clear -> copy(text = "")
        TvKeyboardAction.ToggleCaps -> copy(caps = !caps)
        TvKeyboardAction.TogglePage -> copy(page = if (page == TvKeyboardPage.LETTERS) TvKeyboardPage.SYMBOLS else TvKeyboardPage.LETTERS)
    }

    override fun toString() = "TvKeyboardState(length=${text.length}, page=$page, caps=$caps)"
}

sealed interface TvKeyboardAction {
    data class Type(val value: String) : TvKeyboardAction {
        override fun toString() = "Type(length=${value.length})"
    }
    data object Space : TvKeyboardAction
    data object Delete : TvKeyboardAction
    data object Clear : TvKeyboardAction
    data object ToggleCaps : TvKeyboardAction
    data object TogglePage : TvKeyboardAction
}

/** The sixty-four-foot UI keyboard: six columns by six rows, then its editing and platform actions. */
@Composable
fun TvKeyboard(
    state: TvKeyboardState,
    onStateChange: (TvKeyboardState) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    onMic: (() -> Unit)? = null,
    onUseSystemKeyboard: (() -> Unit)? = null,
    onMoveRightFromGrid: (() -> Boolean)? = null,
    initialFocus: FocusRequester? = null,
    wrapLeftEdge: Boolean = true,
    focus: TvKeyboardFocus? = null,
) {
    val requesters = remember { List(KEY_COUNT) { FocusRequester() } }
    val actionRequesters = remember { List(9) { FocusRequester() } }
    var revealed by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(state.page) }
    var caps by remember { mutableStateOf(state.caps) }
    val shown = state.copy(page = page, caps = caps)
    fun dispatch(action: TvKeyboardAction) {
        val next = shown.reduce(action)
        page = next.page
        caps = next.caps
        onStateChange(next)
    }
    fun RowScope.actionModifier(index: Int, rowStart: Int, rowCount: Int, weight: Float): Modifier {
        val offset = index - rowStart
        val left = actionRequesters[rowStart + (offset + rowCount - 1) % rowCount]
        val right = actionRequesters[rowStart + (offset + 1) % rowCount]
        return Modifier
            .weight(weight)
            .focusRequester(actionRequesters[index])
            .onFocusChanged { if (it.hasFocus) focus?.remember(actionRequesters[index]) }
            .focusProperties {
                if (wrapLeftEdge) this.left = left
                this.right = right
            }
            .onPreviewKeyEvent { event ->
                event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight && offset == rowCount - 1 && consumeGridRight(onMoveRightFromGrid)
            }
    }
    val keys = keyboardKeys(shown)
    Column(modifier.onPreviewKeyEvent { event -> handleHardwareKeyboard(event, ::dispatch, onDone) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (secret && !revealed) "•".repeat(shown.text.length) else shown.text.ifEmpty { " " },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        keys.chunked(COLUMNS).forEachIndexed { row, rowKeys ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowKeys.forEachIndexed { column, key ->
                    val index = row * COLUMNS + column
                    val left = requesters[row * COLUMNS + (column + COLUMNS - 1) % COLUMNS]
                    val right = requesters[row * COLUMNS + (column + 1) % COLUMNS]
                    TvKeyboardKey(
                        key,
                        {
                            val value = if (shown.page == TvKeyboardPage.LETTERS && !shown.caps) key.lowercase() else key
                            dispatch(TvKeyboardAction.Type(value))
                        },
                        Modifier
                            .weight(1f)
                            .then(if (index == 0 && initialFocus != null) Modifier.focusRequester(initialFocus) else Modifier)
                            .focusRequester(requesters[index])
                            .onFocusChanged { if (it.hasFocus) focus?.remember(requesters[index]) }
                            .focusProperties {
                                if (wrapLeftEdge) this.left = left
                                this.right = right
                            }
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown || event.key != Key.DirectionRight || column != COLUMNS - 1 || onMoveRightFromGrid == null) {
                                    false
                                } else {
                                    consumeGridRight(onMoveRightFromGrid)
                                }
                            },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TvKeyboardKey(if (shown.caps) "Caps" else "Shift", { dispatch(TvKeyboardAction.ToggleCaps) }, actionModifier(0, 0, 4, 1f))
            TvKeyboardKey(if (shown.page == TvKeyboardPage.LETTERS) "Symbols" else "ABC", { dispatch(TvKeyboardAction.TogglePage) }, actionModifier(1, 0, 4, 1f))
            TvKeyboardKey("Space", { dispatch(TvKeyboardAction.Space) }, actionModifier(2, 0, 4, 2f))
            TvKeyboardKey("Delete", { dispatch(TvKeyboardAction.Delete) }, actionModifier(3, 0, 4, 1f), onLongClick = { dispatch(TvKeyboardAction.Clear) })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val secondRowCount = 2 + (if (secret) 1 else 0) + (if (onMic != null) 1 else 0) + (if (onUseSystemKeyboard != null) 1 else 0)
            var secondRowIndex = 4
            TvKeyboardKey("Clear", { dispatch(TvKeyboardAction.Clear) }, actionModifier(secondRowIndex++, 4, secondRowCount, 1f))
            if (secret) TvKeyboardKey(if (revealed) "Hide" else "Reveal", { revealed = !revealed }, actionModifier(secondRowIndex++, 4, secondRowCount, 1f))
            onMic?.let { TvKeyboardKey("Mic", it, actionModifier(secondRowIndex++, 4, secondRowCount, 1f)) }
            onUseSystemKeyboard?.let { TvKeyboardKey("System", it, actionModifier(secondRowIndex++, 4, secondRowCount, 1f)) }
            TvKeyboardKey("Done", onDone, actionModifier(secondRowIndex, 4, secondRowCount, 1f), primary = true)
        }
    }
}

/** The grid only takes Right when its destination actually accepted focus. */
internal fun consumeGridRight(onMoveRightFromGrid: (() -> Boolean)?): Boolean = onMoveRightFromGrid?.invoke() == true

/** Lets a physical keyboard type even while its focus rests on the TV key grid. */
internal fun handleHardwareKeyboard(event: KeyEvent, dispatch: (TvKeyboardAction) -> Unit, onDone: () -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown || event.inputSource() != KeySource.KEYBOARD) return false
    when (event.key) {
        Key.Backspace -> dispatch(TvKeyboardAction.Delete)
        Key.Spacebar -> dispatch(TvKeyboardAction.Space)
        Key.Enter, Key.NumPadEnter -> onDone()
        else -> {
            val character = event.utf16CodePoint.toChar()
            if (character.code < 32 || event.utf16CodePoint == 0) return false
            dispatch(TvKeyboardAction.Type(character.toString()))
        }
    }
    return true
}

@Composable
private fun TvKeyboardKey(label: String, onClick: () -> Unit, modifier: Modifier, primary: Boolean = false, onLongClick: (() -> Unit)? = null) {
    PlezySurface(
        onClick,
        modifier.heightIn(min = 44.dp),
        color = if (primary) MaterialTheme.colorScheme.primary else PlezyColors.SurfaceHigh,
        onLongClick = onLongClick,
        onLongClickLabel = if (onLongClick != null) "Clear" else null,
        contentAlignment = Alignment.Center,
    ) {
        Text(label, Modifier.padding(horizontal = 5.dp, vertical = 9.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal fun keyboardKeys(state: TvKeyboardState): List<String> = when (state.page) {
    TvKeyboardPage.LETTERS -> ((if (state.caps) "ABCDEFGHIJKLMNOPQRSTUVWXYZ" else "abcdefghijklmnopqrstuvwxyz") + "0123456789").map(Char::toString)
    TvKeyboardPage.SYMBOLS -> listOf(".", ":", "/", "-", "_", "@", "?", "=", "&", "%", "#", "+", "!", "$", "(", ")", "[", "]", "{", "}", "<", ">", "*", "'", "\"", ",", ";", "|", "\\", "~", "`", "^", "0", "1", "2", "3")
}

private const val COLUMNS = 6
private const val KEY_COUNT = COLUMNS * COLUMNS
