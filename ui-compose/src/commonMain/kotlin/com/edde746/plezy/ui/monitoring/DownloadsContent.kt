package com.edde746.plezy.ui.monitoring

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.monitoring.*
import com.edde746.plezy.presentation.monitoring.MonitorStore
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.*
import com.edde746.plezy.ui.focus.*
import dev.edde746.focus.*
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors

/** Fork: callers choose one foreground-polling surface; a status-only Connections view refreshes once instead. */
@Composable
internal fun rememberMonitor(app: AppSession, services: List<MonitorService>, pollWhileVisible: Boolean): MonitorStore? {
    val profile by app.profiles.active.collectAsState()
    val store = remember(app, profile?.id, services) { app.serviceMonitor(services) } ?: return null
    DisposableEffect(store) { onDispose { store.close() } }
    LaunchedEffect(store, pollWhileVisible) {
        if (pollWhileVisible) store.pollWhileVisible() else store.refresh()
    }
    return store
}

/** Fork: the standalone Downloads surface retains the same visible-only polling behavior as Media Manager Activity. */
@Composable
internal fun DownloadsContent(app: AppSession, modifier: Modifier = Modifier) {
    val store = rememberMonitor(app, MonitorService.downloadClients, pollWhileVisible = true) ?: return
    DownloadsList(store, modifier)
}

/** Fork: stable item keys retain D-pad focus as progress changes every five seconds. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsList(store: MonitorStore, modifier: Modifier = Modifier) {
    val state by store.state.collectAsState()
    var editing by remember { mutableStateOf<MonitorService?>(null) }
    var disconnecting by remember { mutableStateOf<MonitorService?>(null) }
    var removing by remember { mutableStateOf<Pair<MonitorService, DownloadItem>?>(null) }
    val memory = rememberFocusMemory()
    LazyColumn(modifier.layoutProbe("downloads", reportsFocus = false), contentPadding = PaddingValues(LocalPlezyDimens.current.screenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "total") {
            Text(T.monitoring.totalSpeed(T.monitoring.speed((state.rows.sumOf { it.queue?.bytesPerSecond ?: 0 } / 1024).toString())), style = MaterialTheme.typography.titleLarge)
            PlezyButton(T.common.refresh, { store.refresh() }, Modifier.rememberFocus(memory, "refresh").layoutProbe("downloads.refresh"))
            if (state.loading || state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        for (row in state.rows) {
            item(key = row.service.id) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(row.service.title, style = MaterialTheme.typography.titleLarge)
                    Text(if (row.connected) T.arr.configured else T.services.notConnected, color = PlezyColors.TextMuted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlezyButton(if (row.connected) T.arr.editConnection else T.arr.connect, { editing = row.service }, Modifier.rememberFocus(memory, "${row.service.id}.connect").layoutProbe("downloads.${row.service.id}.connect"))
                        if (row.connected) PlezyButton(T.arr.disconnect, { disconnecting = row.service }, Modifier.rememberFocus(memory, "${row.service.id}.disconnect"), style = ButtonStyle.TEXT)
                        row.queue?.paused?.takeIf { row.capabilities?.globalPause == true }?.let { paused ->
                            PlezyButton(if (paused) T.monitoring.resumeQueue else T.monitoring.pauseQueue, { store.setPaused(row.service, null, !paused) }, Modifier.rememberFocus(memory, "${row.service.id}.queue").layoutProbe("downloads.${row.service.id}.queue"), enabled = !state.busy)
                        }
                    }
                    if (row.queue?.paused == true) Text(T.monitoring.queuePaused, color = PlezyColors.TextMuted)
                    row.error?.let { Text(it, color = PlezyColors.Error) }
                    if (row.queue?.items?.isEmpty() == true) Text(T.arr.queueEmpty, color = PlezyColors.TextMuted)
                }
            }
            val items = row.queue?.items.orEmpty()
            items(items.size, key = { "${row.service.id}/${items[it].id}" }) { index ->
                val entry = items[index]
                DownloadItemRow(entry, state.busy || row.capabilities?.itemPause != true, Modifier.rememberFocus(memory, "${row.service.id}/${entry.id}").layoutProbe("downloads.${row.service.id}.${entry.id}"),
                    { store.setPaused(row.service, entry.id, !entry.paused) },
                    { removing = row.service to entry },
                    Modifier.rememberFocus(memory, "${row.service.id}/${entry.id}.remove").layoutProbe("downloads.${row.service.id}.${entry.id}.remove"))
            }
            if (row.connected && row.service == MonitorService.SABNZBD) {
                item(key = "history") {
                    Text(T.monitoring.recentlyCompleted, style = MaterialTheme.typography.titleMedium)
                    row.historyError?.let { Text(T.monitoring.historyFailed(it), color = PlezyColors.Error) }
                    if (row.historyError == null && row.history.isEmpty()) Text(T.monitoring.emptyHistory, color = PlezyColors.TextMuted)
                }
                items(row.history.size, key = { "history/${row.history[it].id}" }) { index ->
                    val entry = row.history[index]
                    PlezySurface({}, Modifier.fillMaxWidth().rememberFocus(memory, "history/${entry.id}"), grows = false, color = PlezyColors.SurfaceHigh) {
                        Text(entry.name, Modifier.padding(16.dp))
                    }
                }
            }
        }
    }
    RestoreFocus(memory, ready = true, fallback = "refresh")
    editing?.let { service -> ServiceConnectDialog(service, { url, key, user, password -> store.connect(service, url, key, user, password); editing = null }, { editing = null }) }
    disconnecting?.let { service -> ConfirmDialog(T.arr.disconnect, T.arr.disconnectConfirm(service.title), confirmLabel = T.arr.disconnect, probe = "downloads.disconnect",
        onConfirm = { store.disconnect(service); disconnecting = null }, onCancel = { disconnecting = null }) }
    removing?.let { (service, entry) -> DownloadRemoveDialog(entry, { store.remove(service, entry.id, false); removing = null }, { store.remove(service, entry.id, true); removing = null }, { removing = null }) }
    state.message?.let { ModalOverlay(T.monitoring.downloads, store::messageShown) { Text(it); PlezyButton(T.common.close, store::messageShown) } }
}

/** Fork: the whole card is a visible, focusable pause/resume button, with a progress indicator and full title. */
@Composable
internal fun DownloadItemRow(entry: DownloadItem, busy: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit, onRemove: (() -> Unit)? = null, removeModifier: Modifier = Modifier) {
    PlezySurface({ if (!busy) onToggle() }, modifier.fillMaxWidth(), grows = false, color = PlezyColors.SurfaceHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(entry.name, style = MaterialTheme.typography.titleMedium)
            val status = when (entry.state) {
                DownloadState.PAUSED -> T.monitoring.paused
                DownloadState.CHECKING -> T.monitoring.checking
                DownloadState.QUEUED -> T.monitoring.waiting
                DownloadState.DOWNLOADING -> T.monitoring.downloading
                DownloadState.SEEDING -> T.monitoring.seeding
                DownloadState.COMPLETED -> T.monitoring.completed
                DownloadState.ERROR -> T.monitoring.error
                DownloadState.STALLED -> T.monitoring.stalled
                DownloadState.OTHER -> entry.status
            }
            Text(listOfNotNull(status, entry.progress?.let { "${(it * 100).toInt()}%" },
                entry.bytesPerSecond?.let { T.monitoring.speed((it / 1024).toString()) },
                entry.eta?.let { T.arr.timeLeft(it) } ?: T.monitoring.etaUnknown,
                entry.bytesLeft?.let { T.monitoring.sizeLeft((it / (1024 * 1024)).toString()) }).joinToString(" · "), color = PlezyColors.MutedContent)
            val progress = entry.progress
            if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(if (entry.paused) T.monitoring.resume else T.monitoring.pause, color = PlezyColors.MutedContent, style = MaterialTheme.typography.labelLarge)
            onRemove?.let { PlezyButton(T.monitoring.remove, it, removeModifier, style = ButtonStyle.TEXT) }
        }
    }
}

/** Fork: an item has separate confirmed paths for queue removal and irreversible file deletion. */
@Composable
private fun DownloadRemoveDialog(entry: DownloadItem, onRemove: () -> Unit, onRemoveWithData: () -> Unit, onDismiss: () -> Unit) {
    var deletingFiles by remember(entry.id) { mutableStateOf(false) }
    if (deletingFiles) ConfirmDialog(T.monitoring.removeWithData, T.monitoring.removeWithDataConfirm(entry.name), T.monitoring.removeWithData, onRemoveWithData, { deletingFiles = false }, "downloads.delete")
    else ConfirmDialog(T.monitoring.remove, T.monitoring.removeConfirm(entry.name), T.monitoring.remove, onRemove, onDismiss, "downloads.remove") { PlezyButton(T.monitoring.removeWithData, { deletingFiles = true }, style = ButtonStyle.DESTRUCTIVE) }
}
