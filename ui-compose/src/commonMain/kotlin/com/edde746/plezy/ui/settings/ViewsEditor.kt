package com.edde746.plezy.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.data.settings.LibraryView
import com.edde746.plezy.data.settings.ViewPreferences
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.ButtonStyle
import com.edde746.plezy.ui.components.ModalOverlay
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.PlezyColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ViewsEditor(app: AppSession, close: () -> Unit) {
    val labels = T.homeEditor
    val initial = remember(app) { app.views.value }
    val libraries by app.sidebarLibraryChoices.collectAsState()
    var draft by remember(initial) { mutableStateOf(initial) }
    var libraryIndex by remember { mutableStateOf(0) }
    var moving by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val dirty = draft != initial
    val library = libraries.getOrNull(libraryIndex)
    val view = library?.let { draft.libraries[it.globalKey] } ?: LibraryView()

    fun update(change: (LibraryView) -> LibraryView) {
        val key = library?.globalKey ?: return
        if (saving) return
        draft = draft.copy(libraries = draft.libraries + (key to change(view)))
    }

    fun leave() {
        if (!saving) {
            if (dirty) discard = true else close()
        }
    }
    fun save() {
        if (saving) return
        if (!dirty) return close()
        saving = true
        failed = false
        scope.launch {
            try {
                app.graph.data.deviceSettings.update(AppSettings.views) { current ->
                    check(current == initial)
                    draft
                }
                close()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }

    ModalOverlay(labels.views, ::leave, initialFocus = first) {
        Text(if (failed) T.settings.saveFailed else labels.hint, style = MaterialTheme.typography.bodyMedium)
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val libraryName = library?.let { listOfNotNull(it.title, it.serverName).joinToString(" · ") } ?: labels.custom
            Adjust("library", labels.library, libraryName, Modifier.focusRequester(first)) { step ->
                if (libraries.isNotEmpty() && !saving) libraryIndex = (libraryIndex + step + libraries.size) % libraries.size
            }
            if (library != null) {
                Adjust("density", labels.density, view.density?.let { "$it%" } ?: labels.inherit) {
                    update { v -> v.copy(density = ((v.density ?: 100) + it * 10).coerceIn(50, 200)) }
                }
                Adjust("posters", T.sizes.posters, view.posters?.let { "$it%" } ?: labels.inherit) {
                    update { v -> v.copy(posters = ((v.posters ?: 100) + it * 5).coerceIn(75, 150)) }
                }
                Adjust("landscape", T.sizes.landscape, view.landscape?.let { "$it%" } ?: labels.inherit) {
                    update { v -> v.copy(landscape = ((v.landscape ?: 100) + it * 5).coerceIn(75, 150)) }
                }
                Adjust("gap", labels.gap, view.gap?.let { "$it dp" } ?: labels.inherit) {
                    update { v -> v.copy(gap = ((v.gap ?: 8) + it).coerceIn(0, 32)) }
                }
                PlezyButton(labels.resetLibrary, {
                    if (!saving) draft = draft.copy(libraries = draft.libraries - library.globalKey)
                }, enabled = view != LibraryView() && !saving, grows = false)
            }
            Adjust("cast", labels.cast, if (draft.cast) labels.visible else labels.hidden) {
                if (!saving) draft = draft.copy(cast = !draft.cast)
            }
            Adjust("extras", labels.extras, if (draft.extras) labels.visible else labels.hidden) {
                if (!saving) draft = draft.copy(extras = !draft.extras)
            }
            Adjust("related", labels.related, if (draft.related) labels.visible else labels.hidden) {
                if (!saving) draft = draft.copy(related = !draft.related)
            }
            Text(labels.buttons, style = MaterialTheme.typography.titleSmall, color = PlezyColors.TextMuted)
            Text(if (moving != null) labels.moving else "", color = PlezyColors.PrimaryText)
            val buttonLabels = mapOf(
                "options" to labels.options, "audio" to labels.audio, "subtitles" to labels.subtitles,
                "chapters" to labels.chapters, "queue" to labels.queue,
            )
            draft.buttons.forEachIndexed { index, id ->
                key(id) {
                    val picked = moving == id
                    PlezyButton(
                        "${index + 1}   ${buttonLabels[id] ?: id}",
                        { moving = if (picked) null else id },
                        Modifier.fillMaxWidth().layoutProbe("views.buttons.$index")
                            .onPreviewKeyEvent { event ->
                                if (!picked) return@onPreviewKeyEvent false
                                val delta = when (event.key) {
                                    Key.DirectionUp -> -1
                                    Key.DirectionDown -> 1
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (event.type == KeyEventType.KeyDown && index + delta in draft.buttons.indices) {
                                    draft = draft.copy(buttons = draft.buttons.toMutableList().apply { add(index + delta, removeAt(index)) })
                                }
                                true
                            },
                        style = if (picked) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                        grows = false, fill = true,
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlezyButton(T.common.save, ::save, Modifier.layoutProbe("views.save"), style = ButtonStyle.PRIMARY, busy = saving, grows = false)
            PlezyButton(T.common.cancel, ::leave, style = ButtonStyle.TEXT, grows = false)
        }
    }
    if (discard) com.edde746.plezy.ui.components.ConfirmDialog(labels.discard, null, T.themeEditor.discard, close, { discard = false }, "views.editor.discard")
}

@Composable
private fun Adjust(key: String, label: String, value: String, modifier: Modifier = Modifier, adjust: (Int) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ink = if (focused) PlezyColors.OnPrimary else PlezyColors.Text
    Row(
        modifier.fillMaxWidth().layoutProbe("views.editor.$key").onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent {
                val step = when (it.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (it.type == KeyEventType.KeyDown) adjust(step)
                true
            }
            .clip(MaterialTheme.shapes.medium)
            .background(if (focused) PlezyColors.Primary else PlezyColors.SurfaceHigh)
            .clickable { adjust(1) }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("‹  $value  ›", Modifier.widthIn(max = 180.dp), color = ink, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
