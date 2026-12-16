package com.edde746.plezy.ui.components

import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edde746.plezy.settings.TvKeyboardSize
import com.edde746.plezy.ui.theme.LocalAppearance
import com.edde746.plezy.input.KeySource
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.player.inputSource
import com.edde746.plezy.ui.theme.PlezyColors

enum class TvKeyboardPage { LETTERS, SYMBOLS }
enum class TvKeyboardShift { OFF, SHIFT, CAPS_LOCK }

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
    val shift: TvKeyboardShift = TvKeyboardShift.OFF,
) {
    fun reduce(action: TvKeyboardAction): TvKeyboardState = when (action) {
        is TvKeyboardAction.Type -> copy(
            text = text + action.value,
            shift = if (shift == TvKeyboardShift.SHIFT && action.value.any(Char::isLetter)) TvKeyboardShift.OFF else shift,
        )
        is TvKeyboardAction.HardwareType -> copy(text = text + action.value)
        TvKeyboardAction.Space -> copy(text = text + " ")
        TvKeyboardAction.Delete -> copy(text = text.dropLast(1))
        TvKeyboardAction.Clear -> copy(text = "")
        TvKeyboardAction.ToggleShift -> copy(shift = when (shift) {
            TvKeyboardShift.OFF -> TvKeyboardShift.SHIFT
            TvKeyboardShift.SHIFT -> TvKeyboardShift.CAPS_LOCK
            TvKeyboardShift.CAPS_LOCK -> TvKeyboardShift.OFF
        })
        TvKeyboardAction.TogglePage -> copy(page = if (page == TvKeyboardPage.LETTERS) TvKeyboardPage.SYMBOLS else TvKeyboardPage.LETTERS)
    }

    override fun toString() = "TvKeyboardState(length=${text.length}, page=$page, shift=$shift)"
}

sealed interface TvKeyboardAction {
    data class Type(val value: String) : TvKeyboardAction {
        override fun toString() = "Type(length=${value.length})"
    }
    data class HardwareType(val value: String) : TvKeyboardAction {
        override fun toString() = "HardwareType(length=${value.length})"
    }
    data object Space : TvKeyboardAction
    data object Delete : TvKeyboardAction
    data object Clear : TvKeyboardAction
    data object ToggleShift : TvKeyboardAction
    data object TogglePage : TvKeyboardAction
}

/** Five full-width, non-staggered rows; the dock action row makes a maximum six-row layout. */
internal fun keyboardRows(state: TvKeyboardState): List<List<String>> = when (state.page) {
    TvKeyboardPage.LETTERS -> listOf(
        "1234567890".map(Char::toString),
        listOf(".", "@", "_", "/", ":", "\$", "#", "%", "&", "!"),
        (if (state.shift != TvKeyboardShift.OFF) "QWERTYUIOP" else "qwertyuiop").map(Char::toString),
        (if (state.shift != TvKeyboardShift.OFF) "ASDFGHJKL" else "asdfghjkl").map(Char::toString) + "-",
        listOf("Shift") + (if (state.shift != TvKeyboardShift.OFF) "ZXCVBNM" else "zxcvbnm").map(Char::toString) + "Delete",
    )
    TvKeyboardPage.SYMBOLS -> listOf(
        "1234567890".map(Char::toString),
        listOf("(", ")", "[", "]", "{", "}", "+", "=", "?", "~"),
        listOf("*", "'", "\"", ",", ";", "|", "\\", "`", "^", "<"),
        listOf(">", "-", "€", "£", "¥", "§", "©", "®", "±", "×"),
        listOf("÷", "°", "•", "…", "«", "»", "¿", "¡", "¬", "Delete"),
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

private const val KEYBOARD_ROWS = 6
private const val KEYBOARD_COLUMNS = 10

/** A fixed requester slot keeps focus stable when one page has shorter rows than the other. */
internal fun keyboardRequesterSlot(row: Int, column: Int): Int {
    require(row in 0 until KEYBOARD_ROWS) { "Keyboard row out of range: $row" }
    require(column in 0 until KEYBOARD_COLUMNS) { "Keyboard column out of range: $column" }
    return row * KEYBOARD_COLUMNS + column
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
    /** Fork: the platform is listening for speech: the mic key fills with the accent. */
    micListening: Boolean = false,
) {
    // Fork: preserve the original layout at LARGE while reducing the six-row dock on TV.
    val size = LocalAppearance.current.tvKeyboardSize
    val gap = when (size) { TvKeyboardSize.COMPACT -> 3.dp; TvKeyboardSize.STANDARD -> 6.dp; TvKeyboardSize.LARGE -> 8.dp }
    var page by remember { mutableStateOf(state.page) }
    var shift by remember { mutableStateOf(state.shift) }
    val shown = state.copy(page = page, shift = shift)
    val hasMic = keyboardHasMic(secret, onMic != null)
    val rows = keyboardRows(shown) + listOf(keyboardActionRow(hasMic, onUseSystemKeyboard != null, shown.page))
    val requesters = remember { List(KEYBOARD_ROWS) { List(KEYBOARD_COLUMNS) { FocusRequester() } } }
    val backPress = LocalBackPress.current
    fun dispatch(action: TvKeyboardAction) {
        val next = shown.reduce(action)
        page = next.page
        shift = next.shift
        onStateChange(next)
    }
    fun actionFor(label: String): (() -> Unit) = when (label) {
        "Shift" -> { { dispatch(TvKeyboardAction.ToggleShift) } }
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
        "Shift", "Delete", "&123", "ABC", "Mic", "Done" -> 1.45f
        "Space" -> 3.5f
        else -> 1f
    }
    fun verticalDestination(row: Int, column: Int, delta: Int): FocusRequester? {
        val target = row + delta
        if (target !in rows.indices) return null
        val targetColumn = (column * rows[target].size / rows[row].size).coerceIn(0, rows[target].lastIndex)
        return requesters[target][targetColumn]
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier
                // Fork: the sizes differ in width too, or Compact was barely smaller than Large.
                .widthIn(max = when (size) { TvKeyboardSize.COMPACT -> 540.dp; TvKeyboardSize.STANDARD -> 720.dp; TvKeyboardSize.LARGE -> Dp.Unspecified })
                .fillMaxWidth()
                .background(PlezyColors.Surface, RoundedCornerShape(24.dp))
                .border(1.dp, PlezyColors.Hairline, RoundedCornerShape(24.dp))
                .padding(14.dp)
                .onPreviewKeyEvent { event -> handleHardwareKeyboard(event, ::dispatch, onDone) },
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            rows.forEachIndexed { rowIndex, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEachIndexed { column, label ->
                        val index = keyboardRequesterSlot(rowIndex, column)
                        val left = requesters[rowIndex][(column + row.lastIndex) % row.size]
                        val right = requesters[rowIndex][(column + 1) % row.size]
                        TvKeyboardKey(
                            label = label,
                            size = size,
                            shift = shown.shift,
                            onClick = actionFor(label),
                            modifier = keyboardKeyModifier(
                                index = index,
                                initialFocus = initialFocus,
                                requester = requesters[rowIndex][column],
                                left = left,
                                right = right,
                                up = verticalDestination(rowIndex, column, -1),
                                down = verticalDestination(rowIndex, column, 1),
                                rememberFocus = { focus?.remember(requesters[rowIndex][column]) },
                                onMoveUp = if (rowIndex == 0) onMoveUpFromTopRow else null,
                                onBack = onBack,
                                backPress = backPress,
                            ).weight(keyboardWeight(label)),
                            primary = label == "Done" || label == "Mic" && micListening,
                            listening = label == "Mic" && micListening,
                            dimmed = rowIndex == 0,
                            onLongClick = if (label == "Delete") ({ dispatch(TvKeyboardAction.Clear) }) else null,
                        )
                    }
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
    backPress: BackPress,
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
        when (event.key) {
            Key.DirectionUp -> event.type == KeyEventType.KeyDown && onMoveUp?.invoke() == true
            Key.Back, Key.Escape -> backPress.handle(event) { onBack?.invoke() }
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
            dispatch(TvKeyboardAction.HardwareType(character.toString()))
        }
    }
    return true
}

@Composable
private fun TvKeyboardKey(
    label: String,
    size: TvKeyboardSize,
    shift: TvKeyboardShift,
    onClick: () -> Unit,
    modifier: Modifier,
    primary: Boolean = false,
    dimmed: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    listening: Boolean = false,
) {
    val height = when (size) { TvKeyboardSize.COMPACT -> 26.dp; TvKeyboardSize.STANDARD -> 38.dp; TvKeyboardSize.LARGE -> 44.dp }
    val padding = when (size) { TvKeyboardSize.COMPACT -> 2.dp; TvKeyboardSize.STANDARD -> 7.dp; TvKeyboardSize.LARGE -> 9.dp }
    // Fork: a focused key grows past its slot; draw it above its neighbours, which are laid out (and drawn) after it,
    // so the key to its right no longer clips its right edge.
    var focused by remember { mutableStateOf(false) }
    PlezySurface(
        onClick,
        modifier.zIndex(if (focused) 1f else 0f).onFocusChanged { focused = it.hasFocus }.heightIn(min = height),
        color = when {
            primary -> MaterialTheme.colorScheme.primary
            dimmed -> PlezyColors.Surface
            else -> PlezyColors.SurfaceHigh
        },
        onLongClick = onLongClick,
        onLongClickLabel = if (onLongClick != null) "Clear" else null,
        contentAlignment = Alignment.Center,
    ) {
        when (label) {
            "Mic" -> MicKeyContent(listening, padding)
            // Fork: "aA" like phone keyboards: muted when off, accent when shifted, underlined while caps lock holds.
            "Shift" -> Box(Modifier.padding(horizontal = 5.dp, vertical = padding).semantics {
                contentDescription = if (shift == TvKeyboardShift.CAPS_LOCK) "Caps lock" else "Shift"
            }, contentAlignment = Alignment.Center) {
                val glyph = keyLabelSize("aA", size)
                Text(
                    "aA",
                    style = androidx.compose.ui.text.TextStyle(fontSize = glyph, lineHeight = glyph, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                    color = if (shift == TvKeyboardShift.OFF) PlezyColors.MutedContent else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
                if (shift == TvKeyboardShift.CAPS_LOCK) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).width(keyIconSize(size)).height(2.dp)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(1.dp)),
                    )
                }
            }
            "Delete" -> Icon(PlezyIcons.Backspace, contentDescription = "Delete", modifier = Modifier.padding(vertical = padding).size(keyIconSize(size)))
            "Space" -> Icon(PlezyIcons.SpaceBar, contentDescription = "Space", modifier = Modifier.padding(vertical = padding).size(keyIconSize(size) * 2.2f, keyIconSize(size) * 1.4f))
            // Fork: a single character fills its key; word keys (Space, Done, &123…) stay smaller to fit.
            else -> {
                val glyph = keyLabelSize(label, size)
                Text(
                    label,
                    Modifier.padding(horizontal = 4.dp),
                    style = androidx.compose.ui.text.TextStyle(fontSize = glyph, lineHeight = glyph, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Fork: an icon key's glyph size (Delete, Space). */
internal fun keyIconSize(size: TvKeyboardSize): Dp = when (size) { TvKeyboardSize.COMPACT -> 18.dp; TvKeyboardSize.STANDARD -> 22.dp; TvKeyboardSize.LARGE -> 24.dp }

/** Fork: a key's text size: one character fills most of the key's height; a word label is smaller so it fits. */
internal fun keyLabelSize(label: String, size: TvKeyboardSize): androidx.compose.ui.unit.TextUnit = if (label.length == 1) {
    when (size) { TvKeyboardSize.COMPACT -> 16.sp; TvKeyboardSize.STANDARD -> 23.sp; TvKeyboardSize.LARGE -> 26.sp }
} else {
    when (size) { TvKeyboardSize.COMPACT -> 12.sp; TvKeyboardSize.STANDARD -> 15.sp; TvKeyboardSize.LARGE -> 16.sp }
}

/**
 * Fork: the mic key. While the platform listens it says so whatever has focus: the icon turns red with a pulsing red
 * ring and a "Listening" label beside it (focus on the key draws over its fill, so the fill alone didn't show it).
 */
@Composable
private fun MicKeyContent(listening: Boolean, padding: androidx.compose.ui.unit.Dp) {
    if (!listening) {
        Icon(PlezyIcons.Mic, contentDescription = "Voice search", modifier = Modifier.padding(vertical = padding))
        return
    }
    val pulse by androidx.compose.animation.core.rememberInfiniteTransition(label = "mic").animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween<Float>(700), androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "micPulse",
    )
    val red = androidx.compose.ui.graphics.Color(0xFFFF4D4D)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(26.dp).graphicsLayer { alpha = pulse; scaleX = 0.8f + 0.2f * pulse; scaleY = 0.8f + 0.2f * pulse }
                .background(red.copy(alpha = 0.45f), androidx.compose.foundation.shape.CircleShape))
            Icon(PlezyIcons.Mic, contentDescription = "Listening", tint = androidx.compose.ui.graphics.Color.White)
        }
        Text("Listening", maxLines = 1, fontSize = 12.sp, lineHeight = 12.sp)
    }
}
