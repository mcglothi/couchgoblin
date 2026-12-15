package com.edde746.plezy.ui.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.image.Artwork
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.youtube.YouTubeMode
import com.edde746.plezy.presentation.youtube.YouTubePhase
import com.edde746.plezy.presentation.youtube.YouTubeStore
import com.edde746.plezy.presentation.youtube.YouTubeUiState
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.adaptive.LocalWindowLayout
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import com.edde746.plezy.ui.components.EmptyState
import com.edde746.plezy.ui.components.ErrorState
import com.edde746.plezy.ui.components.HeaderScaffold
import com.edde746.plezy.ui.components.LoadingState
import com.edde746.plezy.ui.components.PlezyChip
import com.edde746.plezy.ui.components.PlezySurface
import com.edde746.plezy.ui.components.SearchField
import com.edde746.plezy.ui.components.SectionTitle
import com.edde746.plezy.ui.components.SystemBackHandler
import com.edde746.plezy.ui.components.TimedToast
import com.edde746.plezy.ui.components.TvKeyboard
import com.edde746.plezy.ui.components.TvKeyboardState
import com.edde746.plezy.ui.components.rememberTvKeyboardFocus
import com.edde746.plezy.ui.components.usesInAppTvKeyboard
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.image.RemoteImage
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalAppearance
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors
import com.edde746.plezy.youtube.YouTubeVideo
import dev.edde746.focus.FocusMemory
import dev.edde746.focus.RestoreFocus
import dev.edde746.focus.rememberFocus
import dev.edde746.focus.rememberFocusMemory
import kotlinx.coroutines.flow.filter

/**
 * Fork: YouTube browse and search destination ([Route.YouTube]).
 * Shows Trending and Search results from the configured public Piped/Invidious API instance as 16:9 cards,
 * supports the in-app TV keyboard and voice search on TV, and hands playback off to SmartTube, YouTube, or the browser.
 */
@Composable
fun YouTubeScreen(app: AppSession, modifier: Modifier = Modifier) {
    val store = remember(app) { app.youTube(Route.YouTube) } ?: return
    val state by store.state.collectAsState()
    val memory = rememberFocusMemory()
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store) { store.messages.collect { toast = it } }
    LaunchedEffect(app) {
        app.navigator.reselected.filter { it == TopLevelDestination.YOUTUBE }.collect {
            memory.focus(FIELD_KEY)
        }
    }
    YouTubeScreenContent(
        state = state,
        store = store,
        memory = memory,
        toast = toast,
        onToastShown = { toast = null },
        modifier = modifier,
    )
}

@Composable
internal fun YouTubeScreenContent(
    state: YouTubeUiState,
    store: YouTubeStore,
    memory: FocusMemory = rememberFocusMemory(),
    toast: String? = null,
    onToastShown: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()
    val firstVideoKey by rememberUpdatedState(state.videos.firstOrNull()?.let(::videoKey))
    LaunchedEffect(store) {
        store.focusFirstResult.collect {
            gridState.scrollToItem(0)
            repeat(FIRST_RESULT_FRAMES) {
                withFrameNanos { }
                if (firstVideoKey?.let(memory::focus) == true) return@collect
            }
        }
    }
    val desktop = LocalWindowLayout.current.formFactor == FormFactor.DESKTOP
    val refreshChord = Modifier.onPreviewKeyEvent { event ->
        val chord = desktop && event.type == KeyEventType.KeyDown && event.key == Key.R &&
            !event.isShiftPressed && !event.isAltPressed && (event.isCtrlPressed != event.isMetaPressed)
        if (chord) store.refresh()
        chord
    }
    val tv = LocalAppearance.current.tv
    val useInAppKeyboard = tv && usesInAppTvKeyboard()
    Box(modifier.fillMaxSize().then(refreshChord).layoutProbe("youtube", reportsFocus = false)) {
        if (useInAppKeyboard) {
            TvYouTubeScreen(state, store, memory, gridState, Modifier.fillMaxSize())
        } else {
            StandardYouTubeScreen(state, store, memory, gridState, tv, Modifier.fillMaxSize())
        }
        toast?.let {
            TimedToast(
                it,
                "youtube.toast",
                onShown = onToastShown,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = LocalPlezyDimens.current.sectionSpacing),
                isError = true,
            )
        }
    }
    RestoreFocus(memory, ready = true, fallback = firstVideoKey ?: FIELD_KEY)
}

@Composable
private fun TvYouTubeScreen(
    state: YouTubeUiState,
    store: YouTubeStore,
    memory: FocusMemory,
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val keyboardInitialFocus = remember { FocusRequester() }
    val keyboardFocus = rememberTvKeyboardFocus()
    val fieldRequester = remember { FocusRequester() }
    val rowState = rememberLazyListState()
    var keyboardOpen by remember { mutableStateOf(false) }
    var systemKeyboardRequest by remember { mutableStateOf(0) }
    val platform = LocalPlezyPlatform.current

    fun upTarget(): String? = state.videos.firstOrNull()?.let(::videoKey) ?: FIELD_KEY

    fun dismissKeyboard() {
        keyboardOpen = false
        if (upTarget()?.let(memory::focus) != true) fieldRequester.requestFocus()
    }

    fun openKeyboard(): Boolean {
        keyboardOpen = true
        return true
    }

    LaunchedEffect(keyboardOpen) {
        if (keyboardOpen) keyboardInitialFocus.requestFocus()
    }
    LaunchedEffect(platform, store) {
        platform.voiceInputRequests.collect {
            platform.startVoiceInput(onPartial = store::setQuery) { words ->
                store.setQuery(words)
                store.submit()
                keyboardOpen = false
            }
        }
    }

    Column(
        modifier.fillMaxSize().padding(horizontal = LocalPlezyDimens.current.screenPadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SearchField(
                text = state.query,
                hint = T.youtube.searchHint,
                onText = store::setQuery,
                onSubmit = {
                    store.submit()
                    keyboardOpen = false
                    false
                },
                probe = "youtube.field",
                clearProbe = "youtube.clear",
                modifier = Modifier.weight(1f),
                fieldModifier = Modifier
                    .focusRequester(fieldRequester)
                    .rememberFocus(memory, FIELD_KEY)
                    .onPreviewKeyEvent { event ->
                        if (!keyboardOpen && event.type == KeyEventType.KeyDown &&
                            event.key in setOf(Key.DirectionCenter, Key.ButtonA, Key.Enter, Key.NumPadEnter)
                        ) {
                            openKeyboard()
                        } else {
                            false
                        }
                    },
                searching = state.searching,
                systemKeyboardRequest = systemKeyboardRequest,
                handleBack = false,
            )
            PlezyChip(
                label = T.youtube.trending,
                selected = state.mode == YouTubeMode.TRENDING,
                onClick = {
                    keyboardOpen = false
                    store.clearSearch()
                },
                modifier = Modifier.rememberFocus(memory, TRENDING_CHIP_KEY).layoutProbe("youtube.trending"),
                tab = true,
            )
            PlezyChip(
                label = T.youtube.refresh,
                selected = false,
                onClick = store::refresh,
                modifier = Modifier.rememberFocus(memory, REFRESH_CHIP_KEY).layoutProbe("youtube.refresh"),
            )
        }
        SectionTitle(sectionHeader(state))
        if (keyboardOpen) {
            val moveDownToKeyboard = Modifier.onPreviewKeyEvent { event ->
                event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown &&
                    (keyboardFocus.requestFocus() || keyboardInitialFocus.requestFocus())
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (state.phase) {
                    YouTubePhase.LOADING -> LoadingState()
                    YouTubePhase.FAILED -> ErrorState(
                        title = state.error ?: T.youtube.instanceError(state.instanceUrl),
                        message = T.youtube.instanceErrorHint,
                        onRetry = store::refresh,
                        modifier = moveDownToKeyboard,
                    )
                    YouTubePhase.EMPTY -> EmptyState(
                        message = emptyMessage(state),
                        icon = PlezyIcons.SmartDisplay,
                    )
                    YouTubePhase.LOADED -> LazyRow(
                        state = rowState,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth().layoutProbe("youtube.results", reportsFocus = false),
                    ) {
                        items(state.videos, key = { it.videoId }) { video ->
                            YouTubeVideoCard(
                                video = video,
                                tv = true,
                                onClick = { store.selectVideo(video) },
                                modifier = Modifier
                                    .width(260.dp)
                                    .rememberFocus(memory, videoKey(video))
                                    .then(moveDownToKeyboard)
                                    .layoutProbe("youtube.video.${video.videoId}")
                                    .testTag("youtube-card-${video.videoId}"),
                            )
                        }
                    }
                }
            }
            TvKeyboard(
                state = TvKeyboardState(state.query),
                onStateChange = { next -> store.setQuery(next.text) },
                onDone = {
                    dismissKeyboard()
                    store.submit()
                },
                onMic = if (platform.voiceInputAvailable) {
                    {
                        platform.startVoiceInput(onPartial = store::setQuery) { words ->
                            store.setQuery(words)
                            store.submit()
                            keyboardOpen = false
                        }
                    }
                } else {
                    null
                },
                micListening = platform.voiceListening.collectAsState().value,
                onUseSystemKeyboard = {
                    keyboardOpen = false
                    systemKeyboardRequest++
                },
                onMoveUpFromTopRow = { upTarget()?.let(memory::focus) ?: false },
                onBack = {
                    dismissKeyboard()
                    true
                },
                initialFocus = keyboardInitialFocus,
                focus = keyboardFocus,
            )
        } else {
            YouTubeGridBody(
                state = state,
                store = store,
                memory = memory,
                gridState = gridState,
                tv = true,
                contentPadding = PaddingValues(bottom = LocalPlezyDimens.current.sectionSpacing),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
    SystemBackHandler(enabled = keyboardOpen) { dismissKeyboard() }
}

@Composable
private fun StandardYouTubeScreen(
    state: YouTubeUiState,
    store: YouTubeStore,
    memory: FocusMemory,
    gridState: LazyGridState,
    tv: Boolean,
    modifier: Modifier = Modifier,
) {
    HeaderScaffold(
        modifier = modifier,
        filters = { padding, _ ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(padding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SearchField(
                        text = state.query,
                        hint = T.youtube.searchHint,
                        onText = store::setQuery,
                        onSubmit = {
                            store.submit()
                            false
                        },
                        probe = "youtube.field",
                        clearProbe = "youtube.clear",
                        modifier = Modifier.weight(1f),
                        fieldModifier = Modifier.rememberFocus(memory, FIELD_KEY),
                        searching = state.searching,
                    )
                    PlezyChip(
                        label = T.youtube.trending,
                        selected = state.mode == YouTubeMode.TRENDING,
                        onClick = store::clearSearch,
                        modifier = Modifier.rememberFocus(memory, TRENDING_CHIP_KEY).layoutProbe("youtube.trending"),
                        tab = true,
                    )
                    PlezyChip(
                        label = T.youtube.refresh,
                        selected = false,
                        onClick = store::refresh,
                        modifier = Modifier.rememberFocus(memory, REFRESH_CHIP_KEY).layoutProbe("youtube.refresh"),
                    )
                }
                SectionTitle(sectionHeader(state), Modifier.padding(padding))
            }
        },
    ) {
        YouTubeGridBody(
            state = state,
            store = store,
            memory = memory,
            gridState = gridState,
            tv = tv,
            contentPadding = PaddingValues(
                horizontal = LocalPlezyDimens.current.screenPadding,
                vertical = 12.dp,
            ),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun YouTubeGridBody(
    state: YouTubeUiState,
    store: YouTubeStore,
    memory: FocusMemory,
    gridState: LazyGridState,
    tv: Boolean,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    when (state.phase) {
        YouTubePhase.LOADING -> LoadingState(modifier)
        YouTubePhase.FAILED -> ErrorState(
            title = state.error ?: T.youtube.instanceError(state.instanceUrl),
            message = T.youtube.instanceErrorHint,
            onRetry = store::refresh,
            modifier = modifier.layoutProbe("youtube.error"),
        )
        YouTubePhase.EMPTY -> EmptyState(
            message = emptyMessage(state),
            icon = PlezyIcons.SmartDisplay,
            modifier = modifier.layoutProbe("youtube.empty"),
        )
        YouTubePhase.LOADED -> LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (tv) 250.dp else 230.dp),
            state = gridState,
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = modifier.layoutProbe("youtube.grid", reportsFocus = false),
        ) {
            items(state.videos, key = { it.videoId }) { video ->
                YouTubeVideoCard(
                    video = video,
                    tv = tv,
                    onClick = { store.selectVideo(video) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .rememberFocus(memory, videoKey(video))
                        .layoutProbe("youtube.video.${video.videoId}")
                        .testTag("youtube-card-${video.videoId}"),
                )
            }
        }
    }
}

/** Fork: One 16:9 YouTube video card with thumbnail, duration/LIVE badge, title, and channel subtitle. */
@Composable
internal fun YouTubeVideoCard(
    video: YouTubeVideo,
    tv: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val subtitle = remember(video.channel, video.publishedText) {
        listOfNotNull(video.channel.takeIf { it.isNotBlank() }, video.publishedText?.takeIf { it.isNotBlank() })
            .joinToString(" · ")
    }
    PlezySurface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = PlezyColors.SurfaceHigh,
        grows = tv,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                    .background(PlezyColors.Surface),
            ) {
                RemoteImage(
                    artwork = Artwork.fixed(video.thumbnailUrl),
                    contentDescription = video.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    fallback = {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                PlezyIcons.SmartDisplay,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = PlezyColors.TextMuted,
                            )
                        }
                    },
                )
                video.formattedDuration?.let { badge ->
                    val badgeLabel = if (video.isLive || badge == "LIVE") T.youtube.live else badge
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .background(
                                if (video.isLive || badge == "LIVE") PlezyColors.Error else Color.Black.copy(alpha = 0.82f),
                                RoundedCornerShape(6.dp),
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    video.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = PlezyColors.Text,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = PlezyColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun sectionHeader(state: YouTubeUiState): String =
    if (state.mode == YouTubeMode.SEARCH && state.query.isNotBlank()) T.youtube.searchResults(state.query.trim()) else T.youtube.trending

private fun emptyMessage(state: YouTubeUiState): String =
    if (state.mode == YouTubeMode.SEARCH && state.query.isNotBlank()) T.youtube.noResults(state.query.trim()) else T.youtube.emptyTrending

private fun videoKey(video: YouTubeVideo): String = "yt/${video.videoId}"

private const val FIELD_KEY = "youtube/field"
private const val TRENDING_CHIP_KEY = "youtube/trending"
private const val REFRESH_CHIP_KEY = "youtube/refresh"
private const val FIRST_RESULT_FRAMES = 6
