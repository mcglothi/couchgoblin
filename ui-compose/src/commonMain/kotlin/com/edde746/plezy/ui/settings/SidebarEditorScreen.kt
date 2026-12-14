package com.edde746.plezy.ui.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.presentation.navigation.SidebarLayout
import com.edde746.plezy.presentation.navigation.SidebarLayoutEntry
import com.edde746.plezy.presentation.navigation.SidebarLayoutItem
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.components.SystemBackHandler
import kotlinx.coroutines.launch

/** Fork: one editor for every persisted sidebar entry, including unavailable services and libraries. */
@Composable
internal fun SidebarEditorScreen(app: AppSession) {
    val entries by app.sidebarLayoutEntries.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    SettingsPageFrame(T.settings.editSidebar, app, hub = false, toasts = remember { SettingsToasts() }) {
        SidebarEditor(entries, { items -> scope.launch { error = app.setSidebarLayout(items) } }, Modifier.weight(1f))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun SidebarEditor(entries: List<SidebarLayoutEntry>, onChange: (List<SidebarLayoutItem>) -> Unit, modifier: Modifier = Modifier) {
    var moving by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    val scroll = rememberScrollState()
    SystemBackHandler(enabled = moving != null) { moving = null }
    LaunchedEffect(entries.isNotEmpty()) { if (entries.isNotEmpty()) first.requestFocus() }
    Column(modifier.fillMaxWidth().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(T.settings.editSidebarDescription, style = MaterialTheme.typography.bodyMedium)
        entries.forEachIndexed { index, entry -> key(entry.state.id) {
            val id = entry.state.id
            val items = entries.map { it.state }
            val active = moving == id
            val move: (Int) -> Unit = { delta -> onChange(SidebarLayout.move(items, id, delta)) }
            Row(Modifier.fillMaxWidth().then(if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small) else Modifier)
                .onPreviewKeyEvent { event ->
                    if (!active) false else when (event.key) {
                        Key.DirectionUp, Key.DirectionDown -> {
                            if (event.type == KeyEventType.KeyDown) move(if (event.key == Key.DirectionUp) -1 else 1)
                            true
                        }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Back, Key.Escape -> {
                            if (event.type == KeyEventType.KeyUp) moving = null
                            true
                        }
                        else -> false
                    }
                }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Checkbox(entry.state.visible, onCheckedChange = null)
                Column(Modifier.weight(1f)) {
                    PlezyButton(entry.title, {
                        onChange(items.map { if (it.id == id) it.copy(visible = !it.visible) else it })
                    }, Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(first) else Modifier), enabled = entry.hideable, grows = false)
                    (entry.unavailableReason ?: entry.subtitle)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                PlezyButton(if (active) T.common.doneEditing else T.libraries.move, { moving = if (active) null else id }, enabled = entry.movable, grows = false)
                PlezyButton("↑", { move(-1) }, enabled = entry.movable && index > 0, grows = false)
                PlezyButton("↓", { move(1) }, enabled = entry.movable && index < entries.lastIndex, grows = false)
            }
        } }
    }
}
