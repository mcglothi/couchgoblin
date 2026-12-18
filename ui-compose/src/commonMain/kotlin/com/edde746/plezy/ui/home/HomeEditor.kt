package com.edde746.plezy.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.presentation.theme.base16.Base16Bundled
import com.edde746.plezy.data.settings.HomeLayout
import com.edde746.plezy.presentation.browse.MediaCardUi
import com.edde746.plezy.presentation.home.HomeUiState
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.ButtonStyle
import com.edde746.plezy.ui.components.CardArtwork
import com.edde746.plezy.ui.components.ConfirmDialog
import com.edde746.plezy.ui.components.ModalOverlay
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalAppearance
import com.edde746.plezy.ui.theme.PlezyColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Same device settings as Appearance. The preview never starts a second Home store or a trailer. */
@Composable
internal fun HomeEditor(app: AppSession, home: HomeUiState? = null, close: () -> Unit) {
    val locks by app.libraryLocks.state.collectAsState()
    if (locks.blocksSettings(com.edde746.plezy.servers.LockGate.SETTINGS_APPEARANCE)) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val appearance = LocalAppearance.current
    val studio = remember(app) { app.homeStudio.value }
    val source = home ?: remember(app) { app.retainedHome() }?.state?.collectAsState()?.value
    var designs by remember(app) { mutableStateOf(studio.designs) }
    var arranging by remember { mutableStateOf(false) }
    val installed by remember(app) { app.graph.data.deviceSettings.observe(AppSettings.base16Installed) }.collectAsState(emptyList())
    val schemes = remember(installed) { (Base16Bundled.schemes + installed).distinctBy { it.id } }
    var managing by remember { mutableStateOf(false) }
    val initial = remember(app) {
        HomeLayout(
            appearance.surfaceCardSizes["home.poster"] ?: 100,
            appearance.surfaceCardSizes["home.landscape"] ?: 100,
            appearance.homeFocusInfo,
            (appearance.homeFocusInfoSize * 100).roundToInt(),
            appearance.homeShortcuts,
            studio.rows,
            app.homeDesignTheme,
        )
    }
    var draft by remember(initial) { mutableStateOf(initial) }
    var discard by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    val rowsFocus = remember { FocusRequester() }
    val revertFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val dirty = draft != initial || designs != studio.designs
    fun leave() {
        if (!saving) {
            if (dirty) discard = true else close()
        }
    }
    fun save() {
        if (saving) return
        if (!dirty) return close()
        saving = true
        failed = null
        scope.launch {
            try {
                app.graph.data.deviceSettings.applyHomeLayout(
                    initial, draft, designs.takeIf { it != studio.designs }, studio.designs, verifyLayout = true,
                )
                close()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: com.edde746.plezy.data.settings.StudioConflict) {
                failed = T.homeEditor.stale
            } catch (_: Exception) {
                failed = T.settings.saveFailed
            } finally {
                saving = false
            }
        }
    }
    var postersFirst by remember { mutableStateOf(false) }
    val labels = T.homeEditor
    val preview = remember(source, draft.rows) { source?.arranged(draft.rows) }
    ModalOverlay(labels.title, ::leave, initialFocus = first, tvBottomDocked = true) {
        Row(Modifier.fillMaxWidth().weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(0.42f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val presets = listOf(HomeLayout(), HomeLayout.cinema, HomeLayout.compact).map { it.copy(rows = draft.rows, theme = draft.theme) }
                val index = presets.indexOf(draft)
                val name = designs.firstOrNull { it.layout == draft }?.name ?: listOf(labels.standard, labels.cinema, labels.compact).getOrNull(index) ?: labels.custom
                Adjust("preset", labels.preset, name, Modifier.focusRequester(first).focusProperties { up = rowsFocus }) { step ->
                    if (!saving) draft = presets[if (index < 0 && step < 0) presets.lastIndex else (index + step + presets.size) % presets.size]
                }
                Adjust("posters", T.sizes.posters, "${draft.posters}%", Modifier.onFocusChanged { postersFirst = it.isFocused }) {
                    if (!saving) draft = draft.copy(posters = (draft.posters + it * 5).coerceIn(75, 150))
                }
                Adjust("landscape", T.sizes.landscape, "${draft.landscape}%") {
                    if (!saving) draft = draft.copy(landscape = (draft.landscape + it * 5).coerceIn(75, 150))
                }
                Adjust("details", labels.details, if (draft.details) labels.visible else labels.hidden) {
                    if (!saving) draft = draft.copy(details = !draft.details)
                }
                if (draft.details) Adjust("height", labels.height, "${draft.height}%") {
                    if (!saving) draft = draft.copy(height = (draft.height + it * 5).coerceIn(50, 150))
                }
                Adjust("shortcuts", labels.shortcuts, if (draft.shortcuts) labels.visible else labels.hidden, Modifier.focusProperties { down = saveFocus }) {
                    if (!saving) draft = draft.copy(shortcuts = !draft.shortcuts)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlezyButton(T.common.save, ::save, Modifier.focusRequester(saveFocus).focusProperties { right = if (dirty) revertFocus else rowsFocus }.layoutProbe("home.editor.save"), style = ButtonStyle.PRIMARY, busy = saving, grows = false)
                    PlezyButton(labels.original, { if (!saving) { draft = initial; designs = studio.designs } }, Modifier.focusRequester(revertFocus).focusProperties { right = rowsFocus }, enabled = dirty && !saving, grows = false)
                }
            }
            Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(failed ?: labels.hint, style = MaterialTheme.typography.bodyMedium)
                val selected = schemes.indexOfFirst { it.id == draft.theme }
                Adjust("theme", labels.scheme, schemes.getOrNull(selected)?.name ?: labels.keepTheme) { step ->
                    val next = (selected + 1 + step + schemes.size + 1) % (schemes.size + 1) - 1
                    if (!saving) draft = draft.copy(theme = schemes.getOrNull(next)?.id)
                }
                LayoutPreview(draft, preview, postersFirst, Modifier.weight(1f, fill = false))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlezyButton(labels.rows, { arranging = true }, Modifier.focusRequester(rowsFocus).focusProperties { left = if (dirty) revertFocus else saveFocus; down = first }.layoutProbe("home.editor.rows"), enabled = !saving, grows = false)
                    PlezyButton(labels.designs, { managing = true }, Modifier.layoutProbe("home.editor.designs"), enabled = !saving, grows = false)
                }
                val summary = when {
                    source?.hubs?.isNotEmpty() == true && preview?.hubs?.isEmpty() == true -> labels.allHidden
                    else -> preview?.hubs?.joinToString("  ·  ") { it.title }.orEmpty()
                }
                Text(listOfNotNull(labels.unsaved.takeIf { dirty }, summary.takeIf { it.isNotBlank() }).joinToString("   /   "),
                    style = MaterialTheme.typography.labelMedium, color = if (dirty) PlezyColors.PrimaryText else PlezyColors.TextMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (arranging) HomeRowsEditor(source?.hubs.orEmpty(), draft.rows, { draft = draft.copy(rows = it) }, { arranging = false })
    if (managing) HomeDesignsEditor(designs, draft, { designs = it }, { draft = it.layout; managing = false }, { managing = false })
    if (discard) ConfirmDialog(labels.discard, null, T.themeEditor.discard, close, { discard = false }, "home.editor.discard")
}

@Composable
private fun Adjust(key: String, label: String, value: String, modifier: Modifier = Modifier, adjust: (Int) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ink = if (focused) PlezyColors.OnPrimary else PlezyColors.Text
    Row(
        modifier.fillMaxWidth().layoutProbe("home.editor.$key").onFocusChanged { focused = it.isFocused }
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

@Composable
private fun LayoutPreview(draft: HomeLayout, home: HomeUiState?, postersFirst: Boolean, modifier: Modifier) {
    val cards = remember(home) {
        (listOfNotNull(home?.continueWatching) + home?.hubs.orEmpty()).flatMap { it.items }.distinctBy { it.id }
    }
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.large).background(PlezyColors.Background)) {
        val unit = maxWidth / 960f
        Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).padding(unit * 16), verticalArrangement = Arrangement.spacedBy(unit * 9)) {
            if (draft.details) {
                Row(Modifier.fillMaxWidth().height(unit * (100 + draft.height)).clip(MaterialTheme.shapes.medium).background(PlezyColors.SurfaceHigh),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(12.dp)) {
                        Text(cards.firstOrNull()?.title ?: T.sizes.previewTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(cards.firstOrNull()?.summary ?: if (cards.isEmpty()) T.sizes.previewDescription else cards.first().caption.orEmpty(),
                            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = PlezyColors.TextMuted)
                    }
                    val hero = cards.firstOrNull()
                    if (hero == null) SampleArt(0, Modifier.fillMaxHeight().fillMaxWidth(0.36f))
                    else CardArtwork(hero, Modifier.fillMaxHeight().aspectRatio(hero.shape.aspect.toFloat()))
                }
            }
            // Keep the active strip on screen even with a tall panel and large cards.
            val posters = cards.filter { it.shape == CardShape.POSTER }
            val wide = cards.filter { it.shape.aspect > 1 }
            val posterWidth = unit * 150 * draft.posters / 100
            val wideWidth = unit * 260 * draft.landscape / 100
            if (postersFirst) PreviewStrip(posters, posterWidth, 2f / 3f)
            else PreviewStrip(wide, wideWidth, 16f / 9f)
            if (draft.shortcuts) Row(horizontalArrangement = Arrangement.spacedBy(unit * 12)) {
                repeat(5) { Box(Modifier.size(unit * 132, unit * 40).background(PlezyColors.AccentRest, MaterialTheme.shapes.large)) }
            }
            if (postersFirst) PreviewStrip(wide, wideWidth, 16f / 9f)
            else PreviewStrip(posters, posterWidth, 2f / 3f)
        }
        if (cards.isEmpty()) Text(T.homeEditor.sample, Modifier.align(Alignment.BottomEnd).background(PlezyColors.Background).padding(6.dp),
            style = MaterialTheme.typography.labelMedium, color = PlezyColors.TextMuted)
    }
}

@Composable
private fun PreviewStrip(cards: List<MediaCardUi>, width: androidx.compose.ui.unit.Dp, aspect: Float) {
    Row(Modifier.fillMaxWidth().wrapContentWidth(Alignment.Start, unbounded = true), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(9) { i ->
            val frame = Modifier.width(width).aspectRatio(aspect).clip(MaterialTheme.shapes.small)
            val card = cards.getOrNull(i)
            if (card != null) CardArtwork(card, frame)
            else SampleArt(i + if (aspect > 1) 1 else 3, frame)
        }
    }
}

// Offline artwork for empty shelves. No network request or dependency on a connected server.
@Composable
private fun SampleArt(index: Int, modifier: Modifier) {
    val sky = when (index % 5) {
        0 -> Color(0xffda865d)
        1 -> Color(0xff508ca4)
        2 -> Color(0xffab6076)
        3 -> Color(0xff62978c)
        else -> Color(0xff887abb)
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xff242a40), sky, Color(0xffffd29a))))
        drawCircle(Color(0xffffdfa6), minOf(w, h) * 0.18f, Offset(w * (0.28f + 0.11f * (index % 5)), h * 0.43f))
        repeat(3) { layer ->
            val ridge = Path().apply {
                moveTo(0f, h)
                for (i in 0..12) {
                    val y = 0.51f + layer * 0.135f + 0.13f * kotlin.math.sin(i * 0.87f + index + layer * 2f)
                    lineTo(w * i / 12f, h * (y + if (i % 2 == 0) 0.04f else 0f))
                }
                lineTo(w, h)
                close()
            }
            drawPath(ridge, Color(0xff101826).copy(alpha = 0.42f + layer * 0.21f))
        }
    }
}
