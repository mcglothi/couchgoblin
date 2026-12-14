package com.edde746.plezy.ui.focus

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusEnterExitScope
import androidx.compose.ui.focus.focusProperties
import dev.edde746.focus.FocusMemory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Left: the move from a right-hand pane back into the column beside it. */
val EnterFromRight: Set<FocusDirection> = setOf(FocusDirection.Left)

/** Left and Right: a column with content on both sides (a middle column). */
val EnterSideways: Set<FocusDirection> = setOf(FocusDirection.Left, FocusDirection.Right)

/**
 * Fork: a column beside other content (a list of sections beside the section's pane, a list of channels beside the
 * guide, seasons beside episodes) that a sideways D-pad move enters on its selected item, the one that opened what
 * is beside it, instead of the item that happens to sit level with focus. Without it Compose picks the item nearest
 * the move, so after scrolling the pane, Left lands on whatever row is on screen beside it.
 *
 * [focus] moves focus to the selected item and is true if it did. When the item isn't composed (a lazy list scrolled
 * it away), [index] gives its index in [scrollTo]'s list: the move is cancelled, the list scrolls to the item and
 * focus goes to it a frame later. [index] null (nothing selected, or the item not in the list) leaves the move to
 * Compose. Applies to [directions] only, while [enabled] (typically TV, where focus moves by D-pad). Makes the element
 * a focus group: put it on the column itself, not on a container that also holds the pane beside it.
 */
@Composable
fun Modifier.enterSelected(
    focus: () -> Boolean,
    index: () -> Int? = { null },
    scrollTo: suspend (Int) -> Unit = {},
    directions: Set<FocusDirection> = EnterFromRight,
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    val scope = rememberCoroutineScope()
    val currentFocus by rememberUpdatedState(focus)
    val currentIndex by rememberUpdatedState(index)
    val currentScroll by rememberUpdatedState(scrollTo)
    // A group, so onEnter runs only for a move from outside the column, not for moves between its own items.
    return focusProperties {
        onEnter = { if (requestedFocusDirection in directions) enterOnSelected(scope, currentFocus, currentIndex(), currentScroll) }
    }.focusGroup()
}

/**
 * [enterSelected]'s move, for a group that already has its own `onEnter` ([tvRow]'s `enter`): focuses the selected
 * item with [focus]; when it isn't composed and [index] is known, cancels the move, scrolls with [scrollTo] and
 * focuses it a frame later. Leaves the move to Compose otherwise.
 */
fun FocusEnterExitScope.enterOnSelected(
    scope: CoroutineScope,
    focus: () -> Boolean,
    index: Int?,
    scrollTo: suspend (Int) -> Unit,
) {
    if (focus() || index == null) return
    cancelFocusChange()
    scope.launch {
        scrollTo(index)
        withFrameNanos { }
        focus()
    }
}

/** [enterSelected] for a column that is a [LazyListState] list: [index] is the selected item's index in [list]. */
@Composable
fun Modifier.enterSelected(
    list: LazyListState,
    focus: () -> Boolean,
    index: () -> Int?,
    directions: Set<FocusDirection> = EnterFromRight,
    enabled: Boolean = true,
): Modifier = enterSelected(focus, index, { list.scrollToItem(it) }, directions, enabled)

/** [enterSelected] for a column that is a [LazyGridState] grid: [index] is the selected item's index in [grid]. */
@Composable
fun Modifier.enterSelected(
    grid: LazyGridState,
    focus: () -> Boolean,
    index: () -> Int?,
    directions: Set<FocusDirection> = EnterFromRight,
    enabled: Boolean = true,
): Modifier = enterSelected(focus, index, { grid.scrollToItem(it) }, directions, enabled)

/** [enterSelected] keyed by [memory]: focuses the element remembered under [key] ([rememberFocus]). */
@Composable
fun Modifier.enterSelected(
    memory: FocusMemory,
    key: () -> String?,
    list: LazyListState? = null,
    index: () -> Int? = { null },
    directions: Set<FocusDirection> = EnterFromRight,
    enabled: Boolean = true,
): Modifier = enterSelected(
    focus = { key()?.let(memory::focus) == true },
    index = { if (key() == null) null else index() },
    scrollTo = { list?.scrollToItem(it) },
    directions = directions,
    enabled = enabled,
)
