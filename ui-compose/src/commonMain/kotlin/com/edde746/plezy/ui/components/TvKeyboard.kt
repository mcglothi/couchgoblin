package com.edde746.plezy.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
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

enum class TvKeyboardPage { LETTERS, SYMBOLS }

/** Remembers the selected key while the keyboard stays composed. */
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

/** Small reducer shared by remote, hardware-keyboard, and test input. */
data class TvKeyboardState(
    val text: String = "",
    val page: TvKeyboardPage = TvKeyboardPage.LETTERS,
    val caps: Boolean = false,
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

/** Four full-width, non-staggered rows. The fourth keeps editing actions with the letters page. */
internal fun keyboardRows(state: TvKeyboardState): List<List<String>> = when (state.page) {
    TvKeyboardPage.LETTERS -> listOf(
        "1234567890".map(Char::toString),
        (if (state.caps) "QWERTYUIOP" else "qwertyuiop").map(Char::toString),
        (if (state.caps) "ASDFGHJKL" else "asdfghjkl").map(Char::toString) + "-",
        listOf("Caps") + (if (state.caps) "ZXCVBNM" else "zxcvbnm").map(Char::toString) + "Delete",
    )
    TvKeyboardPage.SYMBOLS -> listOf(
        "1234567890".map(Char::toString),
        listOf(".", ":", "/", "_", "@", "?", "=", "&", "#", "%"),
        listOf("+", "!", "~", "*", "(", ")", "[", "]", "{", "}"),
        listOf("\"", "'", ",", ";", "|", "\\", "`", "^", "-", "Delete"),
    )
}

/** The dock's action row; Mic is intentionally absent for secret or unavailable voice entry. */
internal fun keyboardHasMic(secret: Boolean, available: Boolean): Boolean = available && !secret

internal fun keyboardActionRow(hasMic: Boolean, hasSystemKeyboard: Boolean, page: TvKeyboardPage): List<String> = buildList {
    add(if (page == TvKeyboardPage.LETTERS) "&123" else "ABC")
    if (hasMic) add("Mic")
    add("Space")
    add("Clear")
    if (hasSystemKeyboard) add("System")
    add("Done")
}

/** The horizontal destination in a row: D-pad left/right always wraps at its ends. */
internal fun keyboardWrap(row: List<String>, label: String, right: Boolean): String {
    val index = row.indexOf(label)
    require(index >= 0) { "Keyboard row does not contain $label" }
    return row[(index + if (right) 1 else row.lastIndex) % row.size]
}

/** The sixty-four-foot keyboard, docked as one full-width QWERTY panel. */
@Composable
fun TvKeyboard(
    state: TvKeyboardState,
    onStateChange: (TvKeyboardState) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    onMic: (() -> Unit)? = null,
    onUseSystemKeyboard: (() -> Unit)? = null,
    onMoveUpFromTopRow: (() -> Boolean)? = null,
    onBack: (() -> Boolean)? = null,
    initialFocus: FocusRequester? = null,
    focus: TvKeyboardFocus? = null,
) {
    var page by remember { mutableStateOf(state.page) }
    var caps by remember { mutableStateOf(state.caps) }
    val shown = state.copy(page = page, caps = caps)
    val hasMic = keyboardHasMic(secret, onMic != null)
    val rows = keyboardRows(shown) + listOf(keyboardActionRow(hasMic, onUseSystemKeyboard != null, shown.page))
    val requesters = remember { List(48) { FocusRequester() } }
    val starts = remember(rows.map { it.size }) {
        buildList {
            var next = 0
            rows.forEach { row -> add(next); next += row.size }
        }
    }
    fun dispatch(action: TvKeyboardAction) {
        val next = shown.reduce(action)
        page = next.page
        caps = next.caps
        onStateChange(next)
    }
    fun actionFor(label: String): (() -> Unit) = when (label) {
        "Caps" -> { { dispatch(TvKeyboardAction.ToggleCaps) } }
        "Delete" -> { { dispatch(TvKeyboardAction.Delete) } }
        "&123", "ABC" -> { { dispatch(TvKeyboardAction.TogglePage) } }
        "Space" -> { { dispatch(TvKeyboardAction.Space) } }
        "Clear" -> { { dispatch(TvKeyboardAction.Clear) } }
        "Mic" -> requireNotNull(onMic)
        "System" -> requireNotNull(onUseSystemKeyboard)
        "Done" -> onDone
        else -> { { dispatch(TvKeyboardAction.Type(label)) } }
    }
    fun keyboardWeight(label: String): Float = when (label) {
        "Caps", "Delete", "&123", "ABC", "Mic", "Done" -> 1.45f
        "Space" -> 3.5f
        else -> 1f
    }
    fun verticalDestination(row: Int, column: Int, delta: Int): FocusRequester? {
        val target = row + delta
        if (target !in rows.indices) return null
        val targetColumn = (column * rows[target].size / rows[row].size).coerceIn(0, rows[target].lastIndex)
        return requesters[starts[target] + targetColumn]
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(PlezyColors.Surface, RoundedCornerShape(24.dp))
            .border(1.dp, PlezyColors.Hairline, RoundedCornerShape(24.dp))
            .padding(14.dp)
            .onPreviewKeyEvent { event -> handleHardwareKeyboard(event, ::dispatch, onDone) },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { column, label ->
                    val index = starts[rowIndex] + column
                    val left = requesters[starts[rowIndex] + (column + row.lastIndex) % row.size]
                    val right = requesters[starts[rowIndex] + (column + 1) % row.size]
                    TvKeyboardKey(
                        label = label,
                        onClick = actionFor(label),
                        modifier = keyboardKeyModifier(
                            index = index,
                            initialFocus = initialFocus,
                            requester = requesters[index],
                            left = left,
                            right = right,
                            up = verticalDestination(rowIndex, column, -1),
                            down = verticalDestination(rowIndex, column, 1),
                            rememberFocus = { focus?.remember(requesters[index]) },
                            onMoveUp = if (rowIndex == 0) onMoveUpFromTopRow else null,
                            onBack = onBack,
                        ).weight(keyboardWeight(label)),
                        primary = label == "Done",
                        dimmed = rowIndex == 0,
                        onLongClick = if (label == "Delete") ({ dispatch(TvKeyboardAction.Clear) }) else null,
                    )
                }
            }
        }
    }
}

private fun keyboardKeyModifier(
    index: Int,
    initialFocus: FocusRequester?,
    requester: FocusRequester,
    left: FocusRequester,
    right: FocusRequester,
    up: FocusRequester?,
    down: FocusRequester?,
    rememberFocus: () -> Unit,
    onMoveUp: (() -> Boolean)?,
    onBack: (() -> Boolean)?,
): Modifier = Modifier
    .then(if (index == 0 && initialFocus != null) Modifier.focusRequester(initialFocus) else Modifier)
    .focusRequester(requester)
    .onFocusChanged { if (it.hasFocus) rememberFocus() }
    .focusProperties {
        this.left = left
        this.right = right
        if (up != null) this.up = up
        if (down != null) this.down = down
    }
    .onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionUp -> onMoveUp?.invoke() == true
            Key.Back, Key.Escape -> onBack?.invoke() == true
            else -> false
        }
    }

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
private fun TvKeyboardKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    primary: Boolean = false,
    dimmed: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    PlezySurface(
        onClick,
        modifier.heightIn(min = 44.dp),
        color = when {
            primary -> MaterialTheme.colorScheme.primary
            dimmed -> PlezyColors.Surface
            else -> PlezyColors.SurfaceHigh
        },
        onLongClick = onLongClick,
        onLongClickLabel = if (onLongClick != null) "Clear" else null,
        contentAlignment = Alignment.Center,
    ) {
        Text(label, Modifier.padding(horizontal = 5.dp, vertical = 9.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
