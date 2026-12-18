package com.edde746.plezy.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import com.edde746.plezy.data.settings.HomeRowRule
import com.edde746.plezy.data.settings.HomeRows
import com.edde746.plezy.presentation.browse.HubUi
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.ButtonStyle
import com.edde746.plezy.ui.components.IconButtonStyle
import com.edde746.plezy.ui.components.ModalOverlay
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.components.PlezyIconButton
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.PlezyColors

@Composable
internal fun HomeRowsEditor(hubs: List<HubUi>, rows: HomeRows, onChange: (HomeRows) -> Unit, close: () -> Unit) {
    val labels = T.homeEditor
    val byId = remember(hubs) { hubs.associateBy { it.id } }
    val ids = remember(byId, rows.order) { rows.ordered(byId.keys.toList()) }
    var moving by remember { mutableStateOf<String?>(null) }
    var tuning by remember { mutableStateOf<String?>(null) }
    val active = moving?.takeIf { it in byId }
    val first = remember { FocusRequester() }
    val done = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val placeOrClose = { if (active == null) close() else moving = null }

    ModalOverlay(labels.rows, placeOrClose, initialFocus = if (ids.isEmpty()) done else first) {
        Text(when {
            ids.isEmpty() -> labels.emptyRows
            active != null -> labels.moving
            else -> labels.moveHint
        }, color = if (active == null) PlezyColors.Text else PlezyColors.PrimaryText)
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ids.forEachIndexed { index, id ->
                key(id) {
                    val hub = byId.getValue(id)
                    val hidden = id in rows.hidden
                    val picked = active == id
                    val name = listOfNotNull(hub.title, hub.serverName).joinToString(" · ")
                    // A keyed row keeps focus after a move, so focus traversal won't scroll it for us.
                    val inView = remember { BringIntoViewRequester() }
                    LaunchedEffect(picked, index) {
                        if (picked) {
                            withFrameNanos { }
                            inView.bringIntoView()
                        }
                    }
                    Row(Modifier.bringIntoViewRequester(inView), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlezyButton(
                            if (picked) "↕  $name" else "${index + 1}   $name",
                            { moving = if (picked) null else id },
                            Modifier.weight(1f).then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                                .layoutProbe("home.rows.move.$index")
                                .onPreviewKeyEvent { event ->
                                    if (!picked) return@onPreviewKeyEvent false
                                    val delta = when (event.key) {
                                        Key.DirectionUp -> -1
                                        Key.DirectionDown -> 1
                                        Key.DirectionLeft, Key.DirectionRight -> return@onPreviewKeyEvent true
                                        else -> return@onPreviewKeyEvent false
                                    }
                                    if (event.type == KeyEventType.KeyDown && index + delta in ids.indices) {
                                        onChange(rows.move(ids, index, index + delta))
                                    }
                                    true
                                },
                            style = if (picked) ButtonStyle.PRIMARY else if (hidden) ButtonStyle.TEXT else ButtonStyle.SECONDARY,
                            grows = false, fill = true,
                        )
                        PlezyButton(if (hidden) labels.show else labels.hide, {
                            moving = null
                            onChange(rows.copy(hidden = if (hidden) rows.hidden - id else rows.hidden + id))
                        }, Modifier.width(88.dp).layoutProbe("home.rows.toggle.$index"), grows = false)
                        PlezyIconButton(
                            PlezyIcons.Tune, labels.tune, { moving = null; tuning = id },
                            Modifier.layoutProbe("home.rows.tune.$index"),
                            style = if (id in rows.rules) IconButtonStyle.SELECTED else IconButtonStyle.FILLED,
                        )
                    }
                }
            }
        }
        Text(labels.fixed, color = PlezyColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlezyButton(labels.done, close, Modifier.focusRequester(done), style = ButtonStyle.PRIMARY, grows = false)
            PlezyButton(labels.resetRows, { moving = null; onChange(HomeRows()) }, enabled = rows != HomeRows(), grows = false)
        }
    }
    val tuned = tuning?.let { byId[it] }
    if (tuned != null) HomeRowRuleEditor(
        listOfNotNull(tuned.title, tuned.serverName).joinToString(" · "),
        rows.rules[tuned.id] ?: HomeRowRule(),
        { onChange(rows.copy(rules = rows.rules + (tuned.id to it))) },
        { onChange(rows.copy(rules = rows.rules - tuned.id)) },
        { tuning = null },
    )
}

@Composable
private fun HomeRowRuleEditor(name: String, rule: HomeRowRule, onChange: (HomeRowRule) -> Unit, onReset: () -> Unit, close: () -> Unit) {
    val labels = T.homeEditor
    val first = remember { FocusRequester() }
    ModalOverlay(labels.tune, close, initialFocus = first) {
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, color = PlezyColors.PrimaryText)
        RuleAdjust("scale", labels.rowSize, "${rule.scale}%", Modifier.focusRequester(first)) {
            onChange(rule.copy(scale = (rule.scale + it * 5).coerceIn(75, 150)))
        }
        RuleAdjust("limit", labels.limitItems, if (rule.limit == 0) labels.noLimit else "${rule.limit}") {
            onChange(rule.copy(limit = (rule.limit + it).coerceIn(0, 100)))
        }
        val filters = listOf("all", "unwatched", "inProgress")
        val filterLabels = mapOf("all" to labels.allItems, "unwatched" to labels.unwatched, "inProgress" to labels.inProgress)
        RuleAdjust("filter", labels.filter, filterLabels[rule.filter] ?: labels.allItems) {
            val index = filters.indexOf(rule.filter).coerceAtLeast(0)
            onChange(rule.copy(filter = filters[(index + it + filters.size) % filters.size]))
        }
        val sorts = listOf("server", "title", "reverse")
        val sortLabels = mapOf("server" to labels.serverOrder, "title" to labels.alphabetical, "reverse" to labels.reverse)
        RuleAdjust("sort", labels.orderBy, sortLabels[rule.sort] ?: labels.serverOrder) {
            val index = sorts.indexOf(rule.sort).coerceAtLeast(0)
            onChange(rule.copy(sort = sorts[(index + it + sorts.size) % sorts.size]))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlezyButton(labels.done, close, style = ButtonStyle.PRIMARY, grows = false)
            PlezyButton(labels.resetRule, onReset, enabled = rule != HomeRowRule(), grows = false)
        }
    }
}

/** A labelled value that steps with ← → (and a click), as Home's layout controls do. */
@Composable
private fun RuleAdjust(key: String, label: String, value: String, modifier: Modifier = Modifier, adjust: (Int) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ink = if (focused) PlezyColors.OnPrimary else PlezyColors.Text
    Row(
        modifier.fillMaxWidth().layoutProbe("home.rows.rule.$key").onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) adjust(step)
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
