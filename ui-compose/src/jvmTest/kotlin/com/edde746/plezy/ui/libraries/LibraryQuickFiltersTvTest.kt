package com.edde746.plezy.ui.libraries

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.model.LibraryFilter
import com.edde746.plezy.presentation.libraries.LibraryQuickFilter
import com.edde746.plezy.ui.TvFrame
import com.edde746.plezy.ui.components.PlezyButton
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fork: remote Select toggles and keeps focus; arrows traverse chips and enter/leave grid content. */
@OptIn(ExperimentalTestApi::class)
class LibraryQuickFiltersTvTest {
    @Test fun remoteCanToggleTraverseAndLeaveTheChipRow() = runComposeUiTest {
        val chips = listOf(LibraryQuickFilter("unwatched", "Unwatched", "unwatched", "1"), LibraryQuickFilter("4k", "4K", "resolution", "4k"))
        var filters by mutableStateOf(emptyList<LibraryFilter>())
        setContent {
            TvFrame { Column {
                LibraryQuickFilterChips(chips, filters, { id -> filters = chips.first { it.id == id }.toggle(filters) })
                PlezyButton("Grid item", {})
            } }
        }
        onNodeWithText("Unwatched").requestFocus()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        onNodeWithText("Unwatched").assertIsFocused()
        assertEquals(listOf(LibraryFilter("unwatched", listOf("1"))), filters)
        onRoot().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.Enter) }
        onNodeWithText("4K").assertIsFocused()
        assertEquals(2, filters.size)
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithText("Grid item").assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithText("4K").assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf(LibraryFilter("unwatched", listOf("1"))), filters)
    }
}
