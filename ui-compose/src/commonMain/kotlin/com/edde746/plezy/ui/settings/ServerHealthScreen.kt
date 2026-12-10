package com.edde746.plezy.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.backend.HealthStatus
import com.edde746.plezy.servers.EndpointNetworkClass
import com.edde746.plezy.servers.ServerHealth
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.*
import com.edde746.plezy.ui.focus.RestoreFocus
import com.edde746.plezy.ui.focus.rememberFocus
import com.edde746.plezy.ui.focus.rememberFocusMemory
import com.edde746.plezy.ui.navigation.statusBarOverlap
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors
import kotlinx.coroutines.launch

/** Fork: each connected server's endpoint, network and best round trip of three, measured when the screen opens. */
@Composable
fun ServerHealthScreen(app: AppSession) {
    var report by remember { mutableStateOf<List<ServerHealth>?>(null) }
    var measuring by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val measure = {
        if (!measuring) {
            measuring = true
            scope.launch { try { report = app.servers.manager.healthReport() } finally { measuring = false } }
        }
    }
    LaunchedEffect(Unit) { measure() }
    val memory = rememberFocusMemory()
    val list = rememberLazyListState()
    val dimens = LocalPlezyDimens.current
    Column(Modifier.fillMaxSize().padding(top = statusBarOverlap).layoutProbe("serverHealth", reportsFocus = false)) {
        ScreenHeader(T.serverHealth.title, onBack = { app.navigator.back() }, contentTitle = true, scrolled = { list.canScrollBackward }) {
            PlezyChip(if (measuring) T.serverHealth.measuring else T.serverHealth.measure, false, { measure() }, Modifier.rememberFocus(memory, "measure").layoutProbe("serverHealth.measure"))
        }
        if (measuring) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
        LazyColumn(state = list, contentPadding = PaddingValues(dimens.screenPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(T.serverHealth.description, color = PlezyColors.TextMuted) }
            val servers = report.orEmpty()
            if (report != null && servers.isEmpty()) item { Text(T.serverHealth.none) }
            items(servers, key = { it.serverId.value }) { server ->
                val (summary, tint) = summary(server)
                PlezySurface({}, Modifier.fillMaxWidth().rememberFocus(memory, "server/${server.serverId.value}"), grows = false, color = PlezyColors.SurfaceHigh) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(server.name, style = MaterialTheme.typography.titleMedium)
                        Text(summary, color = tint, style = MaterialTheme.typography.bodyLarge)
                        server.url?.let { Text(it, color = PlezyColors.MutedContent, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        if (server.millis.size > 1) Text(T.serverHealth.samples(server.best.toString(), server.millis.joinToString(" / ")), color = PlezyColors.MutedContent)
                    }
                }
            }
        }
    }
    RestoreFocus(memory, ready = true, fallback = "measure")
}

/** "Local network · 12 ms", tinted by how good it is: green on a fast local link, amber on remote or slow, red when down or relayed. */
@Composable
private fun summary(server: ServerHealth): Pair<String, Color> {
    val network = when (server.network) {
        EndpointNetworkClass.LOCAL -> T.serverHealth.local
        EndpointNetworkClass.REMOTE -> T.serverHealth.remote
        EndpointNetworkClass.RELAY -> T.serverHealth.relay
        null -> T.serverHealth.unknown
    }
    val best = server.best
    if (server.status != HealthStatus.ONLINE || best == null) {
        val reason = when (server.status) {
            HealthStatus.AUTH_ERROR -> T.serverHealth.authError
            HealthStatus.ACCESS_DENIED -> T.serverHealth.accessDenied
            else -> T.serverHealth.offline
        }
        return "$network · $reason" to PlezyColors.Error
    }
    val tint = when {
        server.network == EndpointNetworkClass.RELAY || best > 400 -> PlezyColors.Error
        server.network == EndpointNetworkClass.REMOTE || best > 100 -> Color(0xFFE0A030)
        else -> Color(0xFF4CAF50)
    }
    return "$network · ${T.serverHealth.ms(best.toString())}" to tint
}
