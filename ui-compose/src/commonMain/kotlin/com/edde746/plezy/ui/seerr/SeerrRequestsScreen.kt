package com.edde746.plezy.ui.seerr

import com.edde746.plezy.ui.components.TimedToast
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.seerr.SeerrRequestRowUi
import com.edde746.plezy.presentation.seerr.SeerrRequestStage
import com.edde746.plezy.presentation.seerr.SeerrRequestsUiState
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.adaptive.largeFontScale
import com.edde746.plezy.ui.components.ArtworkRow
import com.edde746.plezy.ui.components.EmptyState
import com.edde746.plezy.ui.components.ErrorState
import com.edde746.plezy.ui.components.LoadingState
import com.edde746.plezy.ui.components.PlezyChip
import com.edde746.plezy.ui.components.PlezySurface
import com.edde746.plezy.ui.components.RowInset
import com.edde746.plezy.ui.components.ScreenHeader
import com.edde746.plezy.ui.components.rowArtworkWidth
import com.edde746.plezy.ui.focus.RestoreFocus
import com.edde746.plezy.ui.focus.rememberFocus
import com.edde746.plezy.ui.focus.rememberFocusMemory
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.image.RemoteImage
import com.edde746.plezy.ui.navigation.statusBarOverlap
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors
import com.edde746.plezy.ui.theme.contentDirection

/**
 * Fork: Seerr's newest requests, one row each: poster, title, "2024 · Movie · Jess", and where it stands, with a
 * progress bar while it downloads. A row opens the title's Seerr page. Refresh reloads; the store also reloads on its
 * own while something downloads. Harness names: `seerrRequests.*`.
 */
@Composable
fun SeerrRequestsScreen(app: AppSession, modifier: Modifier = Modifier) {
    var browsing by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(true) }
    val tabs = rememberFocusMemory()
    Column(modifier.fillMaxSize().padding(top = statusBarOverlap)) {
        Row(Modifier.padding(horizontal = LocalPlezyDimens.current.screenPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlezyChip(T.seerrBrowse.browse, browsing, { browsing = true }, Modifier.rememberFocus(tabs, "browse"))
            PlezyChip(T.seerr.requestsTitle, !browsing, { browsing = false }, Modifier.rememberFocus(tabs, "requests"))
        }
        Box(Modifier.weight(1f)) {
            if (browsing) SeerrBrowseScreen(app) else SeerrRequestStatusScreen(app)
        }
    }
}

/** Fork: the request queue is shown on demand so its refresh timer runs only while visible. */
@Composable
private fun SeerrRequestStatusScreen(app: AppSession, modifier: Modifier = Modifier) {
    val store = remember(app) { app.seerrRequests(Route.SeerrRequests) } ?: return
    val state by store.state.collectAsState()
    val foreground by app.graph.visible.collectAsState(true)
    val covered by remember(app) { app.navigator.covered(Route.SeerrRequests) }.collectAsState(false)
    DisposableEffect(store, foreground, covered) {
        if (foreground && !covered) store.ensureFresh() else store.stopPolling()
        onDispose { store.stopPolling() }
    }
    val memory = rememberFocusMemory()
    val list = rememberLazyListState()
    Column(modifier.fillMaxSize().padding(top = statusBarOverlap).layoutProbe("seerrRequests", reportsFocus = false)) {
        ScreenHeader(T.seerr.requestsTitle, onBack = { app.navigator.back() }, contentTitle = true, scrolled = { list.canScrollBackward }) {
            PlezyChip(T.common.refresh, false, store::refresh, Modifier.layoutProbe("seerrRequests.refresh"), leadingIcon = PlezyIcons.Refresh)
        }
        Box(Modifier.fillMaxSize()) {
            when (val shown = state) {
                SeerrRequestsUiState.Loading -> LoadingState()
                is SeerrRequestsUiState.Failed -> ErrorState(shown.text, onRetry = store::refresh)
                SeerrRequestsUiState.Empty -> EmptyState(T.seerr.requestsEmpty, icon = PlezyIcons.Download)
                is SeerrRequestsUiState.Rows -> {
                    val dimens = LocalPlezyDimens.current
                    LazyColumn(
                        state = list,
                        contentPadding = PaddingValues(start = dimens.screenPadding, end = dimens.screenPadding, bottom = dimens.sectionSpacing),
                    ) {
                        items(shown.rows, key = { it.key }) { row ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RequestEntryRow(
                                    row,
                                    Modifier.weight(1f).rememberFocus(memory, row.key).layoutProbe("seerrRequests.row.${row.key}"),
                                ) { row.item?.let { app.navigator.navigate(Route.CatalogDetail(it)) } }
                                // Fork: managers approve or decline what waits, from the couch.
                                if (shown.canManage && row.stage == SeerrRequestStage.WAITING) {
                                    val busy = shown.deciding == row.key
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PlezyChip(T.seerr.approve, false, { if (!busy) store.decide(row.key, approve = true) }, Modifier.layoutProbe("seerrRequests.approve.${row.key}"))
                                        PlezyChip(T.seerr.decline, false, { if (!busy) store.decide(row.key, approve = false) }, Modifier.layoutProbe("seerrRequests.decline.${row.key}"))
                                    }
                                }
                            }
                        }
                    }
                    RestoreFocus(memory, ready = true, fallback = shown.rows.firstOrNull()?.key)
                    shown.message?.let { TimedToast(it, "seerrRequests.message", store::messageShown, Modifier.align(Alignment.BottomCenter), isError = true) }
                }
            }
        }
    }
}

@Composable
private fun RequestEntryRow(row: SeerrRequestRowUi, modifier: Modifier, onClick: () -> Unit) {
    PlezySurface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = listOfNotNull(row.title, row.caption, row.status).joinToString(", ") },
        color = Color.Transparent,
        grows = false,
    ) {
        val stacked = largeFontScale()
        val width = rowArtworkWidth(CardShape.POSTER)
        ArtworkRow(
            stacked,
            gap = RowInset,
            artwork = {
                RemoteImage(row.posterUrl, contentDescription = null, modifier = Modifier.width(width).aspectRatio(2f / 3f).clip(MaterialTheme.shapes.small))
            },
            modifier = Modifier.padding(RowInset),
            textModifier = Modifier.clearAndSetSemantics {},
        ) {
            val muted = PlezyColors.MutedContent
            Text(
                row.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold).contentDirection(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            row.caption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(
                row.status,
                modifier = Modifier.background(stageColor(row.stage).copy(alpha = .15f), MaterialTheme.shapes.small)
                    .border(1.dp, stageColor(row.stage).copy(alpha = .4f), MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (androidx.compose.material3.LocalContentColor.current == PlezyColors.OnPrimary) PlezyColors.OnPrimary else stageColor(row.stage),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            row.progress?.let { progress ->
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.padding(top = 4.dp).fillMaxWidth().height(4.dp))
            }
        }
    }
}

/** The status line's colour: green once watchable, red when it won't come, the accent while it moves, muted waiting. */
@Composable
private fun stageColor(stage: SeerrRequestStage): Color = when (stage) {
    SeerrRequestStage.AVAILABLE, SeerrRequestStage.PARTLY_AVAILABLE -> PlezyColors.Success
    SeerrRequestStage.DECLINED, SeerrRequestStage.FAILED -> PlezyColors.Error
    SeerrRequestStage.DOWNLOADING, SeerrRequestStage.SEARCHING -> PlezyColors.PrimaryText
    SeerrRequestStage.WAITING -> PlezyColors.Warning
}
