package com.edde746.plezy.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import com.edde746.plezy.strings.T
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.presentation.browse.BulkMediaAction
import com.edde746.plezy.presentation.browse.BulkSelection
import com.edde746.plezy.presentation.browse.MediaMenu

/** Fork: scoped to one library query or season; nothing on other grids changes its gestures. */
internal val LocalBulkSelection = staticCompositionLocalOf<BulkSelectionUi?> { null }

internal class BulkSelectionUi(
    val selection: BulkSelection,
    private val loaded: List<MediaItem>,
    val actionsFocus: FocusRequester? = null,
    val itemFocused: ((FocusRequester) -> Unit)? = null,
    private val update: (BulkSelection) -> Unit,
) {
    private fun item(id: String) = loaded.firstOrNull { it.globalKey == id || it.id == id }
        ?: selection.items.values.firstOrNull { it.globalKey == id || it.id == id }
    fun click(id: String): Boolean {
        if (!selection.active) return false
        item(id)?.let { update(selection.toggle(it)) }
        return true
    }
    fun start(id: String): Boolean {
        val item = item(id) ?: return false
        update(selection.toggle(item))
        return true
    }
    fun selected(id: String) = selection.items.values.any { it.globalKey == id || it.id == id }
}

@Composable
internal fun Modifier.bulkSelection(selection: BulkSelectionUi?, id: String): Modifier {
    if (selection == null) return this
    val requester = remember(id) { FocusRequester() }
    val focus = focusRequester(requester).onFocusChanged {
        if (it.hasFocus) selection.itemFocused?.invoke(requester)
    }.focusProperties {
        if (selection.selection.active) selection.actionsFocus?.let { up = it }
    }
    if (!selection.selection.active) return focus
    val checked = selection.selected(id)
    val color = MaterialTheme.colorScheme.primary
    return focus.semantics { selected = checked }.then(
        if (checked) Modifier.border(3.dp, color, androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.2f)) else Modifier,
    )
}

@Composable
internal fun BulkSelectionHost(
    menu: MediaMenu?,
    loaded: List<MediaItem>,
    resetKey: Any?,
    refresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var selection by remember(resetKey) { mutableStateOf(BulkSelection()) }
    var canDelete by remember(menu, selection.items) { mutableStateOf(menu?.canBulkDelete(selection.items.values.toList()) == true) }
    LaunchedEffect(menu, selection.items) {
        canDelete = menu?.resolveBulkDelete(selection.items.values.toList()) == true
    }
    val focus = LocalFocusManager.current
    val actionsFocus = remember { FocusRequester() }
    var itemFocus by remember(resetKey) { mutableStateOf<FocusRequester?>(null) }
    var barFocused by remember { mutableStateOf(false) }
    fun finish() {
        if (barFocused && itemFocus?.requestFocus() != true) focus.moveFocus(FocusDirection.Down)
        selection = BulkSelection()
    }
    val controller = if (menu == null) null else BulkSelectionUi(
        selection, loaded, actionsFocus, { itemFocus = it },
    ) { selection = it }
    SystemBackHandler(enabled = selection.active) { finish() }
    CompositionLocalProvider(LocalBulkSelection provides controller) {
        Column(modifier.fillMaxSize()) {
            if (selection.active && menu != null) {
                Row(
                    Modifier.onFocusChanged { barFocused = it.hasFocus }.focusGroup().horizontalScroll(rememberScrollState()).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(T.bulkSelection.selected(n = selection.items.size), style = MaterialTheme.typography.titleMedium)
                    fun run(action: BulkMediaAction) {
                        val snapshot = selection.items.values.toList()
                        finish()
                        menu.bulk(snapshot, action, refresh)
                    }
                    val backToItems = Modifier.focusProperties { down = itemFocus ?: FocusRequester.Default }
                    PlezyButton(T.mediaMenu.markAsWatched, modifier = backToItems, enabled = selection.items.isNotEmpty(), onClick = { run(BulkMediaAction.WATCHED) })
                    PlezyButton(T.mediaMenu.markAsUnwatched, modifier = backToItems, enabled = selection.items.isNotEmpty(), onClick = { run(BulkMediaAction.UNWATCHED) })
                    if (canDelete) {
                        PlezyButton(T.common.delete, modifier = backToItems, onClick = { run(BulkMediaAction.DELETE) })
                    }
                    PlezyButton(T.bulkSelection.selectAllLoaded, modifier = backToItems.focusRequester(actionsFocus), onClick = { selection = selection.selectLoaded(loaded) })
                    PlezyButton(T.common.cancel, modifier = backToItems, onClick = { finish() })
                }
            }
            androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { content() }
        }
    }
}
