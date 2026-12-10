package com.edde746.plezy.ui.arr

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.ui.monitoring.DownloadsContent
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.*
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.focus.RestoreFocus
import com.edde746.plezy.ui.focus.rememberFocus
import com.edde746.plezy.ui.focus.rememberFocusMemory
import com.edde746.plezy.ui.focus.rememberKeyboardOnSelect
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.navigation.statusBarOverlap
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors

/** Fork: direct Sonarr and Radarr connections, queue progress and the coming month's releases, reachable from Explore and Services. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArrScreen(app: AppSession) {
    val store = remember(app) { app.arr(Route.Arr) } ?: return
    val state by store.state.collectAsState()
    var calendar by remember { mutableStateOf(false) }
    // Fork: download clients have their own visible-only polling tab.
    val downloadsEnabled by remember(app) { app.graph.data.deviceSettings.observe(AppSettings.downloadClientsEnabled) }.collectAsState(false)
    var downloads by remember { mutableStateOf(false) }
    LaunchedEffect(downloadsEnabled) { if (!downloadsEnabled) downloads = false }
    var editing by remember { mutableStateOf<ArrService?>(null) }
    var disconnecting by remember { mutableStateOf<ArrService?>(null) }
    var reading by remember { mutableStateOf<Pair<String, String>?>(null) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val memory = rememberFocusMemory()
    val dimens = LocalPlezyDimens.current
    Column(Modifier.fillMaxSize().padding(top = statusBarOverlap).layoutProbe("arr", reportsFocus = false)) {
        ScreenHeader(T.arr.mediaManager, onBack = { app.navigator.back() }, contentTitle = true, scrolled = { list.canScrollBackward }) {
            if (!downloads) PlezyChip(T.common.refresh, false, { if (!state.loading) store.refresh() }, Modifier.rememberFocus(memory, "refresh").layoutProbe("arr.refresh"))
        }
        FlowRow(Modifier.padding(horizontal = dimens.screenPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlezyChip(T.arr.queue, !calendar && !downloads, { calendar = false; downloads = false }, Modifier.rememberFocus(memory, "queue").layoutProbe("arr.queue"))
            PlezyChip(T.arr.calendar, calendar && !downloads, { calendar = true; downloads = false }, Modifier.rememberFocus(memory, "calendar").layoutProbe("arr.calendar"))
            if (downloadsEnabled) PlezyChip(T.monitoring.downloads, downloads, { downloads = true }, Modifier.rememberFocus(memory, "downloads").layoutProbe("arr.downloads"))
        }
        if (downloads) {
            DownloadsContent(app, Modifier.weight(1f).fillMaxWidth())
        } else {
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
            LazyColumn(state = list, contentPadding = PaddingValues(dimens.screenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Text(T.arr.description, color = PlezyColors.TextMuted) }
                // Fork: one press fills both connections from the Seerr this profile is signed in to.
                if (store.canImportFromSeerr) item(key = "seerrImport") {
                    PlezyButton(T.arr.importFromSeerr, store::importFromSeerr, Modifier.rememberFocus(memory, "seerrImport").layoutProbe("arr.seerrImport"), icon = PlezyIcons.Download)
                }
                for (row in state.services) {
                    item(key = row.service.id) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(row.service.title, style = MaterialTheme.typography.titleLarge)
                            Text(if (row.connected) T.arr.configured else T.services.notConnected, color = PlezyColors.TextMuted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PlezyButton(if (row.connected) T.arr.editConnection else T.arr.connect, { editing = row.service }, Modifier.rememberFocus(memory, "${row.service.id}.connect").layoutProbe("arr.${row.service.id}.connect"))
                                if (row.connected) PlezyButton(T.arr.disconnect, { disconnecting = row.service }, Modifier.rememberFocus(memory, "${row.service.id}.disconnect"), style = ButtonStyle.TEXT)
                            }
                            row.error?.let { Text(it, color = PlezyColors.Error) }
                            if (row.connected && row.error == null && !state.loading && (if (calendar) row.calendar.isEmpty() else row.queue.isEmpty())) Text(if (calendar) T.arr.calendarEmpty else T.arr.queueEmpty, color = PlezyColors.TextMuted)
                        }
                    }
                    if (calendar) {
                        items(row.calendar.size, key = { "${row.service.id}/calendar/${row.calendar[it].id}" }) { index ->
                            val entry = row.calendar[index]
                            ArrReadRow(entry.title, listOfNotNull(entry.episode, entry.dates.joinToString(" · ") { date ->
                                val label = when (date.substringBefore('|')) { "cinema" -> T.arr.cinema; "digital" -> T.arr.digital; "physical" -> T.arr.physical; else -> null }
                                listOfNotNull(label, date.substringAfter('|').take(10)).joinToString(": ")
                            }).joinToString("\n"), modifier = Modifier.rememberFocus(memory, "${row.service.id}/calendar/${entry.id}"), onRead = { title, caption -> reading = title to caption })
                        }
                    } else {
                        items(row.queue.size, key = { "${row.service.id}/queue/${row.queue[it].id}" }) { index ->
                            val entry = row.queue[index]
                            ArrReadRow(entry.title, listOfNotNull(entry.status, entry.progress?.let { "${(it * 100).toInt()}%" }, entry.timeLeft?.let { T.arr.timeLeft(it) }).joinToString(" · "), entry.progress, Modifier.rememberFocus(memory, "${row.service.id}/queue/${entry.id}")) { title, caption -> reading = title to caption }
                        }
                    }
                }
            }
        }
    }
    // Fork: the tabs exist during reloads; loading must not move focus back from a queue row.
    RestoreFocus(memory, ready = true, fallback = "queue")
    state.message?.let { ModalOverlay(T.arr.title, store::messageShown) { Text(it); PlezyButton(T.common.close, store::messageShown) } }
    reading?.let { (title, caption) -> ModalOverlay(title, { reading = null }) { Text(caption); PlezyButton(T.common.close, { reading = null }) } }
    editing?.let { service -> ArrConnectDialog(service, { url, key -> store.connect(service, url, key); editing = null }, { editing = null }) }
    disconnecting?.let { service ->
        ConfirmDialog(T.arr.disconnect, T.arr.disconnectConfirm(service.title), confirmLabel = T.arr.disconnect, probe = "arr.disconnect", onConfirm = { store.disconnect(service); disconnecting = null }, onCancel = { disconnecting = null })
    }
}

/** Fork: a focusable reader keeps long queues and calendars navigable with a remote. */
@Composable
private fun ArrReadRow(title: String, caption: String, progress: Float? = null, modifier: Modifier = Modifier, onRead: (String, String) -> Unit) {
    PlezySurface({ onRead(title, caption) }, modifier.fillMaxWidth(), grows = false, color = PlezyColors.SurfaceHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(caption, color = PlezyColors.MutedContent)
            progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        }
    }
}

/** Fork: a replacement connection collects its URL first, then a secure API key field that never reveals the saved key. */
@Composable
internal fun ArrConnectDialog(service: ArrService, onSave: (String, String) -> Unit, onDismiss: () -> Unit) {
    val url = remember { TextFieldState() }
    val key = remember { TextFieldState() }
    var urlDone by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (!urlDone) {
        TextFieldDialog(service.title, url, {
            if (runCatching { com.edde746.plezy.arr.normalizeArrUrl(it) }.isSuccess) { error = null; urlDone = true }
            else error = T.arr.invalidConnection
        }, onDismiss, "arr.url", label = T.arr.url, message = T.arr.connectionHelp, error = error)
    } else {
        val focus = remember { FocusRequester() }
        val keyboard = rememberKeyboardOnSelect()
        ModalOverlay(service.title, { urlDone = false }, initialFocus = focus) {
            Text(T.arr.apiKeyHelp)
            PasswordField(state = key, label = T.arr.apiKey, error = error, readOnly = keyboard.readOnly, modifier = Modifier.fillMaxWidth().focusRequester(focus).then(keyboard.modifier).layoutProbe("arr.apiKey"))
            OverlayActions {
                PlezyButton(T.common.cancel, onDismiss, style = ButtonStyle.TEXT)
                PlezyButton(T.common.save, {
                    if (runCatching { com.edde746.plezy.arr.ArrConnection(url.text.toString(), key.text.toString()) }.isSuccess) onSave(url.text.toString(), key.text.toString())
                    else error = T.arr.invalidConnection
                }, Modifier.layoutProbe("arr.save"))
            }
        }
    }
}
