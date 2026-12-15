package com.edde746.plezy.ui.settings

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import com.edde746.plezy.ui.icons.PlezyIcons
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import com.edde746.plezy.ui.probe.layoutProbe
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.presentation.theme.base16.*
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.ThemeMode
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.app.LocalThemePreview
import com.edde746.plezy.ui.components.*
import com.edde746.plezy.ui.theme.PlezyColors
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.focus.*
import dev.edde746.focus.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.time.Instant

/** Fork: Remote-first offline gallery; focus previews at the root, Use persists, Back discards. */
@Composable
internal fun Base16GalleryScreen(app: AppSession, onBuiltIn: () -> Unit) {
    val settings = app.graph.data.deviceSettings
    val gallery = app.graph.base16Gallery
    val schemes by gallery.catalog.collectAsState()
    val refreshed by gallery.lastRefreshed.collectAsState()
    val installed by remember(settings) { settings.observe(AppSettings.base16Installed) }.collectAsState(emptyList())
    val selected by remember(settings) { settings.observe(AppSettings.base16Scheme) }.collectAsState("plezy-amber")
    val mode by remember(settings) { settings.observe(AppSettings.themeMode) }.collectAsState(null)
    val texture by remember(settings) { settings.observe(AppSettings.backgroundTexture) }.collectAsState(null)
    val glow by remember(settings) { settings.observe(AppSettings.cornerGlow) }.collectAsState(true)
    val preview = LocalThemePreview.current
    val scope = rememberCoroutineScope()
    val queryField = remember { TextFieldState() }
    val query = queryField.text.toString()
    val keyboard = rememberKeyboardOnSelect()
    val memory = rememberFocusMemory()
    val dimens = LocalPlezyDimens.current
    val savedAccent by remember(settings) { settings.observe(AppSettings.base16Accent) }.collectAsState(null)
    var applied by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var focusedScheme by remember { mutableStateOf<Base16Scheme?>(null) }
    // Fork: key repeat only updates card focus; the whole-app preview follows settled focus.
    LaunchedEffect(focusedScheme, editing) {
        if (editing) return@LaunchedEffect
        val scheme = focusedScheme ?: return@LaunchedEffect
        delay(220)
        preview.scheme = scheme
        preview.accent = savedAccent.takeIf { selected == scheme.id }?.removePrefix("base0")?.toIntOrNull(16)?.let { scheme.palette[it] }
    }
    DisposableEffect(preview) { onDispose { if (!applied) preview.clear() } }
    var variant by remember { mutableStateOf("all") }
    var refreshing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val draft = preview.scheme ?: schemes.find { it.id == selected } ?: Base16Defaults.PLEZY_AMBER
    val leave: () -> Unit = { preview.clear(); app.navigator.back() }
    SystemBackHandler { leave() }
    val shown = remember(schemes, query, variant) {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        schemes.filter { s -> (variant == "all" || s.variant == variant) && words.all { it in "${s.name} ${s.author} ${s.id}".lowercase() } }
    }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = shown.indexOfFirst { it.id == selected }.coerceAtLeast(0))
    SettingsPageFrame(T.themeGallery.title, app, hub = false, toasts = remember { SettingsToasts() }, onBack = leave) {
        Column(Modifier.fillMaxWidth().padding(horizontal = dimens.screenPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(state = queryField, readOnly = keyboard.readOnly, lineLimits = TextFieldLineLimits.SingleLine, label = { Text(T.themeGallery.search) }, modifier = Modifier.fillMaxWidth().then(keyboard.modifier).remoteLeavesField(queryField, keyboard))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to T.themeGallery.all, "dark" to T.themeGallery.dark, "light" to T.themeGallery.light).forEach { (id, label) ->
                    PlezyChip(label, selected = variant == id, onClick = { variant = id })
                }
                // Fork: chips like the filters beside them, each with its label and icon.
                PlezyChip(T.themeEditor.builtIn, false, { preview.clear(); onBuiltIn() })
                PlezyChip(T.themeGallery.refresh, false, {
                    if (!refreshing) scope.launch {
                        refreshing = true
                        try { failed = !gallery.refresh(force = true) } finally { refreshing = false }
                    }
                }, leadingIcon = PlezyIcons.Refresh)
            }
            Text(refreshed?.let { T.themeGallery.refreshed(com.edde746.plezy.format.formatDate(Instant.fromEpochMilliseconds(it).toString())) } ?: T.themeGallery.never, color = PlezyColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            if (failed) Text(T.themeGallery.refreshFailed, color = PlezyColors.Warning)
        }
        LazyVerticalGrid(state = grid, columns = GridCells.Adaptive(220.dp), modifier = Modifier.weight(1f).padding(horizontal = dimens.screenPadding), contentPadding = PaddingValues(dimens.focusReach + 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shown, key = { it.id }) { scheme ->
                val tokens = remember(scheme) { Base16Tokens.of(scheme) }
                    PlezySurface(onClick = { focusedScheme = scheme; preview.scheme = scheme; preview.accent = savedAccent.takeIf { selected == scheme.id }?.removePrefix("base0")?.toIntOrNull(16)?.let { scheme.palette[it] }; editing = true }, color = Color(scheme.palette[0]), contentColor = Color(tokens.text), modifier = Modifier.fillMaxWidth().rememberFocus(memory, scheme.id).layoutProbe("settings.base16.${scheme.id}").onFocusChanged {
                        if (it.isFocused && (focusedScheme != null || scheme.id != selected)) focusedScheme = scheme
                    }, shape = MaterialTheme.shapes.large) {
                        // Fork: every card the same height: the badge sits in the corner, the metadata on one line.
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val badge = if (selected == scheme.id && (mode == null || mode == ThemeMode.BASE16)) T.themeGallery.inUse
                                else if (installed.any { it.id == scheme.id }) T.themeGallery.added else null
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                Text("Aa", style = MaterialTheme.typography.displaySmall, color = Color(tokens.accent), modifier = Modifier.weight(1f))
                                if (badge != null) Text(
                                    badge, style = MaterialTheme.typography.labelMedium, color = Color(scheme.palette[0]),
                                    modifier = Modifier.background(Color(tokens.accent), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                scheme.palette.subList(8, 16).forEach { Box(Modifier.size(16.dp).background(Color(it), CircleShape)) }
                            }
                            Text(scheme.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            val variant = if (scheme.isLight) T.themeGallery.light else T.themeGallery.dark
                            Text(
                                listOfNotNull(cleanAuthor(scheme.author).takeIf { it.isNotBlank() && !scheme.name.startsWith(it) }, variant).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                color = Color(tokens.text).copy(alpha = 0.7f),
                            )
                        }
                    }
            }
        }
    }
    val cancelEdit = { preview.texture = null; preview.glow = null; preview.accent = savedAccent.takeIf { selected == draft.id }?.removePrefix("base0")?.toIntOrNull(16)?.let { draft.palette[it] }; editing = false }
    if (editing) ModalOverlay(draft.name, cancelEdit) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(draft.name, style = MaterialTheme.typography.titleMedium)
            Text(T.themeGallery.accent, style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                // Fork: the colour itself is the button; the chosen one carries a check.
                for (slot in 8..15) {
                    val key = "base0${slot.toString(16).uppercase()}"
                    val chosen = preview.accent == draft.palette[slot]
                    PlezySurface(
                        onClick = { preview.scheme = draft; preview.accent = draft.palette[slot] },
                        modifier = Modifier.size(40.dp).layoutProbe("settings.base16.accent.$key").semantics { contentDescription = "${T.themeGallery.accent} $key" },
                        shape = CircleShape,
                        color = Color(draft.palette[slot]),
                        selected = chosen,
                        contentAlignment = Alignment.Center,
                    ) {
                        if (chosen) Icon(PlezyIcons.Check, contentDescription = null, Modifier.size(20.dp), tint = Color(draft.palette[0]))
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("none" to T.themeGallery.none, "dots" to T.themeGallery.dots, "grid" to T.themeGallery.grid, "scanlines" to T.themeGallery.scanlines).forEach { (id, label) ->
                    PlezyChip(label, selected = (preview.texture ?: texture ?: if (draft.id.startsWith("docket")) "dots" else "none") == id, onClick = { preview.texture = id })
                }
                PlezyChip(T.themeGallery.glow, selected = preview.glow ?: glow, onClick = { preview.glow = !(preview.glow ?: glow) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlezyButton(T.themeGallery.back, cancelEdit, style = ButtonStyle.TEXT)
                Spacer(Modifier.weight(1f))
                PlezyButton(T.themeGallery.add, { scope.launch { settings.update(AppSettings.base16Installed) { (it + draft).distinctBy { s -> s.id } } } }, style = ButtonStyle.TEXT)
                PlezyButton(T.themeGallery.use, {
                    val accent = preview.accent?.let { color -> (8..15).firstOrNull { draft.palette[it] == color }?.let { "base0${it.toString(16).uppercase()}" } } ?: savedAccent.takeIf { selected == draft.id }
                    scope.launch {
                        if (Base16Bundled.schemes.none { it.id == draft.id }) settings.update(AppSettings.base16Installed) { (it + draft).distinctBy { s -> s.id } }
                        preview.texture?.let { settings.set(AppSettings.backgroundTexture, it) }
                        preview.glow?.let { settings.set(AppSettings.cornerGlow, it) }
                        settings.set(AppSettings.base16Accent, accent)
                        settings.set(AppSettings.base16Scheme, draft.id)
                        settings.set(AppSettings.themeMode, ThemeMode.BASE16)
                        // Keep the root preview until its observed settings have caught up.
                        preview.pendingSave = true
                        applied = true
                        app.navigator.back()
                    }
                }, style = ButtonStyle.PRIMARY)
            }
        }
    }
    RestoreFocus(memory, ready = shown.isNotEmpty(), fallback = selected.takeIf { id -> shown.any { it.id == id } } ?: shown.firstOrNull()?.id)

}

/** Fork: a scheme's author as a name: no e-mail addresses, links or bracketed handles. */
internal fun cleanAuthor(author: String): String = author
    .replace(Regex("""\([^)]*\)|<[^>]*>|https?://\S+|\S+@\S+"""), "")
    .split(',').first().trim().trimEnd(',', '-', '·').trim()
