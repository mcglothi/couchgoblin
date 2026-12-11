package com.edde746.plezy.ui.arr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.edde746.plezy.monitoring.DownloadItem
import com.edde746.plezy.monitoring.MonitorService
import com.edde746.plezy.presentation.arr.ArrServiceUi
import com.edde746.plezy.presentation.arr.ArrUiState
import com.edde746.plezy.presentation.monitoring.MonitorRow
import com.edde746.plezy.presentation.monitoring.MonitorUiState
import com.edde746.plezy.presentation.navigation.ArrTab
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.*
import com.edde746.plezy.ui.focus.FocusMemory
import com.edde746.plezy.ui.focus.RestoreFocus
import com.edde746.plezy.ui.focus.rememberFocus
import com.edde746.plezy.ui.focus.rememberFocusMemory
import com.edde746.plezy.ui.focus.rememberKeyboardOnSelect
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.monitoring.DownloadItemRow
import com.edde746.plezy.ui.monitoring.ServiceConnectDialog
import com.edde746.plezy.ui.monitoring.rememberMonitor
import com.edde746.plezy.ui.navigation.statusBarOverlap
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors

/** Fork: Activity puts every live queue together; Connections is the dedicated setup and repair surface. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArrScreen(app: AppSession, route: Route.Arr) {
    val store = remember(app, route) { app.arr(route) } ?: return
    val state by store.state.collectAsState()
    val downloadsEnabled by remember(app) { app.graph.data.deviceSettings.observe(AppSettings.downloadClientsEnabled) }.collectAsState(false)
    var tab by remember(route) { mutableStateOf(route.initialTab) }
    var editingArr by remember { mutableStateOf<ArrService?>(null) }
    var disconnectingArr by remember { mutableStateOf<ArrService?>(null) }
    var reading by remember { mutableStateOf<Pair<String, String>?>(null) }
    var connectionFocus by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val memory = rememberFocusMemory()
    val dimens = LocalPlezyDimens.current
    Column(Modifier.fillMaxSize().padding(top = statusBarOverlap).layoutProbe("arr", reportsFocus = false)) {
        ScreenHeader(T.arr.mediaManager, onBack = { app.navigator.back() }, contentTitle = true, scrolled = { list.canScrollBackward }) {
            PlezyChip(T.arr.calendarTitle, false, { app.navigator.navigate(Route.Calendar) }, Modifier.rememberFocus(memory, "calendar").layoutProbe("arr.calendar"))
            PlezyChip(T.common.refresh, false, { if (!state.loading) store.refresh() }, Modifier.rememberFocus(memory, "refresh").layoutProbe("arr.refresh"))
        }
        FlowRow(Modifier.padding(horizontal = dimens.screenPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlezyChip(T.arr.activity, tab == ArrTab.ACTIVITY, { connectionFocus = null; tab = ArrTab.ACTIVITY }, Modifier.rememberFocus(memory, "activity").layoutProbe("arr.activity"))
            PlezyChip(T.arr.connections, tab == ArrTab.CONNECTIONS, { connectionFocus = null; tab = ArrTab.CONNECTIONS }, Modifier.rememberFocus(memory, "connections").layoutProbe("arr.connections"))
        }
        when (tab) {
            ArrTab.ACTIVITY -> {
                // Fork: this exists only while Activity is composed, so leaving the tab cancels its five-second poll.
                val monitor = if (downloadsEnabled) rememberMonitor(app, MonitorService.downloadClients, pollWhileVisible = true) else null
                val monitorState = monitor?.state?.collectAsState()?.value ?: MonitorUiState(emptyList())
                ActivityContent(state, monitorState, downloadsEnabled, list, memory, { reading = it }, { service ->
                    connectionFocus = service?.let { "connection.$it.connect" }; tab = ArrTab.CONNECTIONS
                }, { service, item -> monitor?.setPaused(service, item.id, !item.paused) }, { service, paused -> monitor?.setPaused(service, null, paused) }, { service, item, files -> monitor?.remove(service, item.id, files) })
            }
            ArrTab.CONNECTIONS -> {
                // Fork: Connection status refreshes once here; Activity remains the only periodically-polled tab.
                val monitor = rememberMonitor(app, MonitorService.downloadClients + MonitorService.TAUTULLI, pollWhileVisible = false)
                val monitorState = monitor?.state?.collectAsState()?.value ?: MonitorUiState(emptyList())
                ConnectionsContent(app, state, monitorState, downloadsEnabled, list, memory, store.canImportFromSeerr, store::importFromSeerr,
                    { editingArr = it }, { disconnectingArr = it }, { service, url, key, user, password -> monitor?.connect(service, url, key, user, password) }, { monitor?.disconnect(it) })
            }
        }
    }
    RestoreFocus(memory, ready = true, fallback = if (tab == ArrTab.ACTIVITY) "activity" else connectionFocus ?: "connections")
    state.message?.let { ModalOverlay(T.arr.title, store::messageShown) { Text(it); PlezyButton(T.common.close, store::messageShown) } }
    reading?.let { (title, caption) -> ModalOverlay(title, { reading = null }) { Text(caption); PlezyButton(T.common.close, { reading = null }) } }
    editingArr?.let { service -> ArrConnectDialog(service, { url, key -> store.connect(service, url, key); editingArr = null }, { editingArr = null }) }
    disconnectingArr?.let { service -> ConfirmDialog(T.arr.disconnect, T.arr.disconnectConfirm(service.title), T.arr.disconnect, { store.disconnect(service); disconnectingArr = null }, { disconnectingArr = null }, "arr.disconnect") }
}

/** Fork: manager queues precede connected download clients, so D-pad order follows the media workflow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityContent(arr: ArrUiState, monitor: MonitorUiState, downloadsEnabled: Boolean, list: LazyListState, memory: FocusMemory,
    onRead: (Pair<String, String>) -> Unit, onConnections: (String?) -> Unit, onToggleItem: (MonitorService, DownloadItem) -> Unit,
    onToggleQueue: (MonitorService, Boolean) -> Unit, onRemove: (MonitorService, DownloadItem, Boolean) -> Unit) {
    var removing by remember { mutableStateOf<Pair<MonitorService, DownloadItem>?>(null) }
    val arrRows = arr.services.filter { it.connected || it.error != null }
    val downloadRows = if (downloadsEnabled) monitor.rows.filter { it.connected || it.error != null } else emptyList()
    val anythingConnected = arr.services.any { it.connected } || downloadRows.any { it.connected }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().layoutProbe("arr.activity.list", reportsFocus = false), contentPadding = PaddingValues(LocalPlezyDimens.current.screenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "description") { Text(T.arr.description, color = PlezyColors.TextMuted) }
        if (arr.loading || monitor.loading || monitor.busy) item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (!anythingConnected && !arr.loading && (!downloadsEnabled || !monitor.loading)) item(key = "empty") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(T.arr.activityEmpty, color = PlezyColors.TextMuted)
                PlezyButton(T.arr.openConnections, { onConnections(null) }, Modifier.rememberFocus(memory, "activity.connections").layoutProbe("arr.activity.connections"))
            }
        }
        arrRows.forEach { arrSection(it, memory, onRead, onConnections) }
        downloadRows.forEach { downloadSection(it, monitor.busy, memory, onConnections, onToggleItem, onToggleQueue) { item -> removing = it.service to item } }
    }
    removing?.let { (service, item) -> RemoveDownloadDialog(item, { onRemove(service, item, false); removing = null }, { onRemove(service, item, true); removing = null }, { removing = null }) }
}

private fun LazyListScope.arrSection(row: ArrServiceUi, memory: FocusMemory, onRead: (Pair<String, String>) -> Unit, onConnections: (String?) -> Unit) {
    if (row.queue.isNotEmpty() || row.error != null) item(key = "arr/${row.service.id}") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(row.service.title, style = MaterialTheme.typography.titleLarge)
            row.error?.let {
                Text(it, color = PlezyColors.Error)
                PlezyButton(T.arr.fixConnection, { onConnections(row.service.id) }, Modifier.rememberFocus(memory, "arr.${row.service.id}.fix").layoutProbe("arr.${row.service.id}.fix"))
            }
        }
    }
    items(row.queue.size, key = { "arr/${row.service.id}/${row.queue[it].id}" }) { index ->
        val entry = row.queue[index]
        val caption = listOfNotNull(entry.status, entry.progress?.let { "${(it * 100).toInt()}%" }, entry.timeLeft?.let { T.arr.timeLeft(it) }).joinToString(" · ")
        ArrReadRow(entry.title, caption, entry.progress, Modifier.rememberFocus(memory, "arr.${row.service.id}.${entry.id}").layoutProbe("arr.${row.service.id}.${entry.id}")) { title, detail -> onRead(title to detail) }
    }
}

private fun LazyListScope.downloadSection(row: MonitorRow, busy: Boolean, memory: FocusMemory, onConnections: (String?) -> Unit,
    onToggleItem: (MonitorService, DownloadItem) -> Unit, onToggleQueue: (MonitorService, Boolean) -> Unit, onRemove: (DownloadItem) -> Unit) {
    val queueItems = row.queue?.items.orEmpty()
    if (queueItems.isNotEmpty() || row.error != null || row.connected && row.service == MonitorService.SABNZBD) item(key = "download/${row.service.id}") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(row.service.title, style = MaterialTheme.typography.titleLarge)
            row.queue?.paused?.takeIf { row.capabilities?.globalPause == true }?.let { paused ->
                PlezyButton(if (paused) T.monitoring.resumeQueue else T.monitoring.pauseQueue, { onToggleQueue(row.service, !paused) }, Modifier.rememberFocus(memory, "download.${row.service.id}.queue").layoutProbe("arr.download.${row.service.id}.queue"), enabled = !busy)
            }
            row.error?.let {
                Text(it, color = PlezyColors.Error)
                PlezyButton(T.arr.fixConnection, { onConnections(row.service.id) }, Modifier.rememberFocus(memory, "download.${row.service.id}.fix").layoutProbe("arr.download.${row.service.id}.fix"))
            }
        }
    }
    items(queueItems.size, key = { "download/${row.service.id}/${queueItems[it].id}" }) { index ->
        val item = queueItems[index]
        DownloadItemRow(item, busy || row.capabilities?.itemPause != true,
            Modifier.rememberFocus(memory, "download.${row.service.id}.${item.id}").layoutProbe("arr.download.${row.service.id}.${item.id}"),
            { onToggleItem(row.service, item) }, { onRemove(item) }, Modifier.rememberFocus(memory, "download.${row.service.id}.${item.id}.remove").layoutProbe("arr.download.${row.service.id}.${item.id}.remove"))
    }
    if (row.connected && row.service == MonitorService.SABNZBD) {
        item(key = "download/${row.service.id}/history") { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(T.monitoring.recentlyCompleted, style = MaterialTheme.typography.titleMedium); row.historyError?.let { Text(T.monitoring.historyFailed(it), color = PlezyColors.Error) }; if (row.historyError == null && row.history.isEmpty()) Text(T.monitoring.emptyHistory, color = PlezyColors.TextMuted) } }
        items(row.history.size, key = { "download/${row.service.id}/history/${row.history[it].id}" }) { index ->
            val entry = row.history[index]
            PlezySurface({}, Modifier.fillMaxWidth().rememberFocus(memory, "download.history.${entry.id}").layoutProbe("arr.download.history.${entry.id}"), grows = false, color = PlezyColors.SurfaceHigh) { Text(entry.name, Modifier.padding(16.dp)) }
        }
    }
}

/** Fork: removing the queue item and deleting downloaded files are distinct, confirmed choices. */
@Composable
private fun RemoveDownloadDialog(item: DownloadItem, onRemove: () -> Unit, onRemoveWithData: () -> Unit, onDismiss: () -> Unit) {
    var deletingFiles by remember(item.id) { mutableStateOf(false) }
    if (deletingFiles) ConfirmDialog(T.monitoring.removeWithData, T.monitoring.removeWithDataConfirm(item.name), T.monitoring.removeWithData, onRemoveWithData, { deletingFiles = false }, "arr.download.delete")
    else ConfirmDialog(T.monitoring.remove, T.monitoring.removeConfirm(item.name), T.monitoring.remove, onRemove, onDismiss, "arr.download.remove") { PlezyButton(T.monitoring.removeWithData, { deletingFiles = true }, style = ButtonStyle.DESTRUCTIVE) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectionsContent(app: AppSession, arr: ArrUiState, monitor: MonitorUiState, downloadsEnabled: Boolean, list: LazyListState,
    memory: FocusMemory, canImport: Boolean, onImport: () -> Unit, onEditArr: (ArrService) -> Unit,
    onDisconnectArr: (ArrService) -> Unit, onConnectMonitor: (MonitorService, String, String, String, String) -> Unit, onDisconnectMonitor: (MonitorService) -> Unit) {
    var editingMonitor by remember { mutableStateOf<MonitorService?>(null) }
    var disconnectingMonitor by remember { mutableStateOf<MonitorService?>(null) }
    val seerr = app.seerr.session.collectAsState().value
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().layoutProbe("arr.connections.list", reportsFocus = false), contentPadding = PaddingValues(LocalPlezyDimens.current.screenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "requests") { Text(T.arr.requestsAndLibrary, style = MaterialTheme.typography.titleLarge) }
        item(key = "seerr") { ConnectionCard(T.seerr.title, if (seerr != null) T.arr.connected else T.services.notConnected, memory, "seerr", if (seerr != null) T.arr.editConnection else T.arr.connect, onAction = { app.navigator.navigate(if (seerr != null) Route.SeerrSettings else Route.SeerrConnect) }) }
        arr.services.forEach { row -> item(key = "connection/${row.service.id}") { ConnectionCard(row.service.title, connectionStatus(row.connected, row.error), memory, row.service.id, if (row.connected) T.arr.editConnection else T.arr.connect, { onEditArr(row.service) }, if (row.connected) ({ onDisconnectArr(row.service) }) else null) } }
        if (canImport) item(key = "seerr-import") { PlezyButton(T.arr.importFromSeerr, onImport, Modifier.rememberFocus(memory, "seerr.import").layoutProbe("arr.seerr.import"), icon = PlezyIcons.Download) }
        if (!downloadsEnabled) item(key = "downloads-disabled") { Text(T.monitoring.downloadClientsDisabled, color = PlezyColors.TextMuted) }
        else {
            item(key = "downloads-title") { Text(T.monitoring.clientsHeader, style = MaterialTheme.typography.titleLarge) }
            MonitorService.downloadClients.forEach { service ->
                val row = monitor.rows.firstOrNull { it.service == service } ?: MonitorRow(service)
                item(key = "connection/${service.id}") { ConnectionCard(service.title, connectionStatus(row.connected, row.error), memory, service.id, if (row.connected) T.arr.editConnection else T.arr.connect, { editingMonitor = service }, if (row.connected) ({ disconnectingMonitor = service }) else null) }
            }
        }
        item(key = "stats") { Text(T.arr.serverStats, style = MaterialTheme.typography.titleLarge) }
        val tautulli = monitor.rows.firstOrNull { it.service == MonitorService.TAUTULLI } ?: MonitorRow(MonitorService.TAUTULLI)
        item(key = "connection/tautulli") { ConnectionCard(MonitorService.TAUTULLI.title, connectionStatus(tautulli.connected, tautulli.error), memory, MonitorService.TAUTULLI.id, if (tautulli.connected) T.arr.editConnection else T.arr.connect, { editingMonitor = MonitorService.TAUTULLI }, if (tautulli.connected) ({ disconnectingMonitor = MonitorService.TAUTULLI }) else null) }
    }
    editingMonitor?.let { service -> ServiceConnectDialog(service, { url, key, user, password -> onConnectMonitor(service, url, key, user, password); editingMonitor = null }, { editingMonitor = null }) }
    disconnectingMonitor?.let { service -> ConfirmDialog(T.arr.disconnect, T.arr.disconnectConfirm(service.title), T.arr.disconnect, { onDisconnectMonitor(service); disconnectingMonitor = null }, { disconnectingMonitor = null }, "arr.connection.disconnect") }
}

private fun connectionStatus(connected: Boolean, error: String?) = error ?: if (connected) T.arr.connected else T.services.notConnected

/** Fork: every service uses the same card geometry and stable D-pad action keys. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectionCard(name: String, status: String, memory: FocusMemory, id: String, action: String, onAction: () -> Unit, onDisconnect: (() -> Unit)? = null) {
    // Fork: one compact, non-focusable row per service; only its buttons take focus.
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().background(PlezyColors.SurfaceHigh, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))) {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(status, style = MaterialTheme.typography.bodySmall, color = if (status == T.arr.connected || status == T.services.notConnected) PlezyColors.TextMuted else PlezyColors.Error)
            }
            PlezyButton(action, onAction, Modifier.rememberFocus(memory, "connection.$id.connect").layoutProbe("arr.connection.$id.connect"))
            onDisconnect?.let { PlezyButton(T.arr.disconnect, it, Modifier.rememberFocus(memory, "connection.$id.disconnect").layoutProbe("arr.connection.$id.disconnect"), style = ButtonStyle.TEXT) }
        }
    }
}

/** Fork: a focusable reader keeps long manager queues navigable with a remote. */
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
    val url = remember { TextFieldState() }; val key = remember { TextFieldState() }
    var urlDone by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }
    if (!urlDone) TextFieldDialog(service.title, url, { if (runCatching { com.edde746.plezy.arr.normalizeArrUrl(it) }.isSuccess) { error = null; urlDone = true } else error = T.arr.invalidConnection }, onDismiss, "arr.url", label = T.arr.url, message = T.arr.connectionHelp, error = error)
    else {
        val focus = remember { FocusRequester() }; val keyboard = rememberKeyboardOnSelect()
        ModalOverlay(service.title, { urlDone = false }, initialFocus = focus) {
            Text(T.arr.apiKeyHelp)
            PasswordField(state = key, label = T.arr.apiKey, error = error, readOnly = keyboard.readOnly, modifier = Modifier.fillMaxWidth().focusRequester(focus).then(keyboard.modifier).layoutProbe("arr.apiKey"))
            OverlayActions { PlezyButton(T.common.cancel, onDismiss, style = ButtonStyle.TEXT); PlezyButton(T.common.save, { if (runCatching { com.edde746.plezy.arr.ArrConnection(url.text.toString(), key.text.toString()) }.isSuccess) onSave(url.text.toString(), key.text.toString()) else error = T.arr.invalidConnection }, Modifier.layoutProbe("arr.save")) }
        }
    }
}
