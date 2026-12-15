package com.edde746.plezy.ui.search

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import com.edde746.plezy.ui.components.ScrollRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.search.SearchPhase
import com.edde746.plezy.presentation.search.SearchResultUi
import com.edde746.plezy.presentation.search.SearchStore
import com.edde746.plezy.presentation.search.SearchUiState
import com.edde746.plezy.format.formatCount
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.adaptive.LocalWindowLayout
import com.edde746.plezy.ui.adaptive.largeFontScale
import com.edde746.plezy.ui.components.ArtworkRow
import com.edde746.plezy.ui.components.ButtonStyle
import com.edde746.plezy.ui.explore.catalogResults
import com.edde746.plezy.ui.catalog.catalogItemOf
import com.edde746.plezy.ui.components.GroupRow
import com.edde746.plezy.ui.components.EmptyState
import com.edde746.plezy.ui.components.LoadingState
import com.edde746.plezy.ui.components.HeaderScaffold
import com.edde746.plezy.ui.components.MediaRow
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.components.PlezyChip
import com.edde746.plezy.ui.components.PlezySurface
import com.edde746.plezy.ui.components.PosterCard
import com.edde746.plezy.ui.components.RowInset
import com.edde746.plezy.ui.components.SearchField
import com.edde746.plezy.ui.components.ScrimWhileScrolled
import com.edde746.plezy.ui.components.SectionTitle
import com.edde746.plezy.ui.components.SourceLine
import com.edde746.plezy.ui.components.TimedToast
import com.edde746.plezy.ui.components.TvKeyboard
import com.edde746.plezy.ui.components.rememberTvKeyboardFocus
import com.edde746.plezy.ui.components.TvKeyboardState
import com.edde746.plezy.ui.components.SystemBackHandler
import com.edde746.plezy.ui.components.usesInAppTvKeyboard
import com.edde746.plezy.ui.components.rowArtworkWidth
import com.edde746.plezy.ui.detail.PersonPhoto
import dev.edde746.focus.FocusMemory
import dev.edde746.focus.RestoreFocus
import dev.edde746.focus.rememberFocus
import dev.edde746.focus.rememberFocusMemory
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalAppearance
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors
import com.edde746.plezy.ui.theme.contentDirection
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import kotlinx.coroutines.flow.filter

/**
 * Search across the servers ([Route.Search]): its header row ([HeaderScaffold]) holds the search field
 * ([SearchField]: focused as the screen opens, and when asked for:
 * [com.edde746.plezy.presentation.search.SearchStore.focusField]; on TV the keyboard waits for Select, and its Search
 * moves focus to the first result) with Clear once it holds text and the loading indicator while a search runs, and
 * under it the kind chips when the
 * results span several kinds, then the results, under All in groups headed by their kind (Movies, Shows, People…):
 * titles as list rows (selecting one does what selecting the title does
 * anywhere, a long press its menu), people as rows with a round photo (selecting opens their titles). Before a search,
 * what to search for; while one runs with nothing to show, the spinner; then no results, or the failure with Retry.
 * Partial or failed searches say so in a toast. Harness names `search.field`, `search.clear`, `search.filter.<i>`,
 * `search.group.<i>` (a heading), `search.result.<i>` (counted across the groups), `search.retry`.
 */
@Composable
fun SearchScreen(app: AppSession, modifier: Modifier = Modifier) {
    val store = remember(app) { app.search(Route.Search) } ?: return
    val state by store.state.collectAsState()
    val memory = rememberFocusMemory()
    val list = rememberLazyListState()
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store) { store.messages.collect { toast = it } }
    val first by rememberUpdatedState(state.results.firstOrNull()?.let(::resultKey))
    LaunchedEffect(store) {
        store.focusFirstResult.collect {
            list.scrollToItem(0)
            repeat(FIRST_RESULT_FRAMES) {
                withFrameNanos { }
                if (first?.let(memory::focus) == true) return@collect
            }
        }
    }
    // Ctrl+F: the field, once it is composed.
    LaunchedEffect(store) {
        store.fieldFocusRequests.collect {
            repeat(FIRST_RESULT_FRAMES) {
                withFrameNanos { }
                if (memory.focus(FIELD_KEY)) return@collect
            }
        }
    }
    // Search picked again while it shows: the field takes focus.
    LaunchedEffect(app) {
        app.navigator.reselected.filter { it == TopLevelDestination.SEARCH }.collect { memory.focus(FIELD_KEY) }
    }
    val desktop = LocalWindowLayout.current.formFactor == FormFactor.DESKTOP
    // The desktop's refresh chord (Ctrl+R, Cmd+R on a Mac) runs the query on screen again.
    val refreshChord = Modifier.onPreviewKeyEvent { event ->
        val chord = desktop && event.type == KeyEventType.KeyDown && event.key == Key.R && !event.isShiftPressed && !event.isAltPressed &&
            event.isCtrlPressed != event.isMetaPressed
        if (chord) store.refresh()
        chord
    }
    val tv = LocalAppearance.current.tv
    if (tv && usesInAppTvKeyboard()) {
        Box(modifier.fillMaxSize().then(refreshChord).layoutProbe("search", reportsFocus = false)) {
            TvSearchScreen(app, state, store, memory, list, Modifier.fillMaxSize())
            toast?.let { TimedToast(it, "search.toast", onShown = { toast = null }, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalPlezyDimens.current.sectionSpacing)) }
        }
        RestoreFocus(memory, ready = true, fallback = null)
        return
    }
    Box(modifier.fillMaxSize().then(refreshChord).layoutProbe("search", reportsFocus = false)) {
        HeaderScaffold(
            filters = { padding, _ ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchField(
                        state.query,
                        T.search.hint,
                        onText = store::setQuery,
                        // On TV the keyboard's Search focuses the first result once it shows (`focusFirstResult`).
                        onSubmit = {
                            if (tv) store.submit()
                            false
                        },
                        probe = "search.field",
                        clearProbe = "search.clear",
                        modifier = Modifier.padding(padding),
                        fieldModifier = Modifier.rememberFocus(memory, FIELD_KEY),
                        searching = state.searching,
                    )
                    if (state.failedServers.isNotEmpty() && state.phase != SearchPhase.FAILED) {
                        Row(Modifier.padding(padding), verticalAlignment = Alignment.CenterVertically) {
                            Text(T.search.failedServers(state.failedServers.joinToString(", ")), color = PlezyColors.TextMuted, modifier = Modifier.weight(1f))
                            PlezyButton(T.nav.retry, store::refresh, Modifier.rememberFocus(memory, "retryPartial").layoutProbe("search.retryPartial"))
                        }
                    }
                    SearchFilters(state, store, memory, list, padding)
                }
            },
        ) {
            if (state.phase == SearchPhase.IDLE) SearchLanding(app, state, store, memory, list)
            else SearchBody(state, store, memory, list, signInAgain = app::signInAgain, open = { app.navigator.navigate(it) })
        }
        toast?.let { TimedToast(it, "search.toast", onShown = { toast = null }, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalPlezyDimens.current.sectionSpacing)) }
    }
    RestoreFocus(memory, ready = true, fallback = FIELD_KEY)
}

/** TV search keeps its field, chips, and one poster shelf above a full-width bottom dock. */
@Composable
internal fun TvSearchScreen(
    app: AppSession,
    state: SearchUiState,
    store: SearchStore,
    memory: FocusMemory,
    list: LazyListState,
    modifier: Modifier,
) {
    val grid = remember { FocusRequester() }
    val keyboardFocus = rememberTvKeyboardFocus()
    val systemField = remember { FocusRequester() }
    var keyboardOpen by remember { mutableStateOf(true) }
    fun dismissKeyboard() {
        keyboardOpen = false
        if (tvSearchUpTarget(state)?.let(memory::focus) != true) systemField.requestFocus()
    }
    fun openKeyboard(): Boolean {
        keyboardOpen = true
        return true
    }
    LaunchedEffect(keyboardOpen) {
        if (keyboardOpen) grid.requestFocus()
    }
    var systemKeyboardRequest by remember { mutableStateOf(0) }
    val platform = LocalPlezyPlatform.current
    LaunchedEffect(platform, store) {
        platform.voiceInputRequests.collect {
            platform.startVoiceInput(onPartial = store::setQuery) { words ->
                store.setQuery(words)
                store.submit()
            }
        }
    }
    Column(modifier.fillMaxSize().padding(horizontal = LocalPlezyDimens.current.screenPadding, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // This remains a real text field for USB keyboards and the explicit System action.
        SearchField(
            state.query,
            T.search.hint,
            store::setQuery,
            onSubmit = { store.submit(); false },
            probe = "search.field",
            clearProbe = "search.clear",
            fieldModifier = Modifier.focusRequester(systemField).rememberFocus(memory, FIELD_KEY).onPreviewKeyEvent { event ->
                if (!keyboardOpen && event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionCenter || event.key == Key.ButtonA || event.key == Key.Enter || event.key == Key.NumPadEnter)) openKeyboard() else false
            },
            searching = state.searching,
            systemKeyboardRequest = systemKeyboardRequest,
            handleBack = false,
        )
        SearchFilters(state, store, memory, list, PaddingValues())
        TvSearchResultsRow(
            app = app,
            state = state,
            store = store,
            memory = memory,
            list = list,
            onReturnToKeyboard = { if (!keyboardOpen) openKeyboard() else keyboardFocus.requestFocus() || grid.requestFocus() },
            modifier = Modifier.weight(1f),
        )
        if (keyboardOpen) TvKeyboard(
            TvKeyboardState(state.query),
            { next -> store.setQuery(next.text) },
            onDone = { dismissKeyboard(); store.submit() },
            onMic = if (platform.voiceInputAvailable) ({ platform.startVoiceInput(onPartial = store::setQuery) { words -> store.setQuery(words); store.submit() } }) else null,
            micListening = platform.voiceListening.collectAsState().value,
            onUseSystemKeyboard = { keyboardOpen = false; systemKeyboardRequest++ },
            onMoveUpFromTopRow = { tvSearchUpTarget(state)?.let(memory::focus) ?: false },
            onBack = { dismissKeyboard(); true },
            initialFocus = grid,
            focus = keyboardFocus,
        )
    }
    SystemBackHandler(enabled = keyboardOpen) { dismissKeyboard() }
}

/** The TV result area is deliberately one horizontal shelf, including local recents before a query. */
@Composable
private fun TvSearchResultsRow(
    app: AppSession,
    state: SearchUiState,
    store: SearchStore,
    memory: FocusMemory,
    list: LazyListState,
    onReturnToKeyboard: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val moveDown = Modifier.onPreviewKeyEvent { event ->
        event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && tvSearchDownReturnsToKeyboard(state) && onReturnToKeyboard()
    }
    when {
        state.phase == SearchPhase.IDLE && state.recentSearches.isNotEmpty() -> Column(modifier) {
            SectionTitle(T.search.recentSearches)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                items(state.recentSearches, key = { "recent/$it" }) { term ->
                    PlezySurface(
                        onClick = {
                            // Keep a mounted keyboard key focused before this card is replaced by LoadingState.
                            onReturnToKeyboard()
                            store.setQuery(term)
                            store.submit()
                        },
                        modifier = Modifier.width(180.dp).rememberFocus(memory, "recent/$term").then(moveDown).layoutProbe("search.recent.$term"),
                        color = PlezyColors.SurfaceHigh,
                    ) {
                        Text(term, Modifier.padding(16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        state.results.isNotEmpty() -> Column(modifier) {
            SectionTitle("Results")
            LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().layoutProbe("search.results", reportsFocus = false)) {
                items(state.results, key = ::resultKey) { result ->
                    val focus = Modifier.rememberFocus(memory, resultKey(result)).then(moveDown).layoutProbe("search.result.${result.key}").testTag("tv-search-result-${result.key}")
                    when (result) {
                        is SearchResultUi.Media -> PosterCard(result.card, onClick = { store.open(result.key) }, modifier = focus)
                        is SearchResultUi.Person -> TvSearchTextCard(result.name, result.credit, focus) { app.navigator.navigate(result.route) }
                        is SearchResultUi.Request -> TvSearchTextCard(result.title, result.caption, focus) { store.openRequest(result.key) }
                    }
                }
            }
        }
        else -> Box(modifier) {
            SearchBody(state, store, memory, rememberLazyListState(), app::signInAgain, { app.navigator.navigate(it) }, { onReturnToKeyboard() })
        }
    }
}

@Composable
private fun TvSearchTextCard(title: String, caption: String?, modifier: Modifier, onClick: () -> Unit) {
    PlezySurface(onClick, modifier = modifier.width(180.dp), color = PlezyColors.SurfaceHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            caption?.let { Text(it, color = PlezyColors.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * The kind chips over the results (All, Movies, People…): picking one shows its results from the top, wherever the list
 * was scrolled to.
 */
@Composable
internal fun SearchFilters(state: SearchUiState, store: SearchStore, memory: FocusMemory, list: LazyListState, padding: PaddingValues, onReturnToKeyboard: (() -> Unit)? = null) {
    if (state.filters.isEmpty()) return
    ScrollRow(
        Modifier.fillMaxWidth().layoutProbe("search.filters", reportsFocus = false),
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.filters.size) { index ->
            val filter = state.filters[index]
            PlezyChip(
                filter.label,
                selected = filter == state.filter,
                onClick = {
                    store.selectFilter(filter)
                    list.requestScrollToItem(0)
                },
                modifier = Modifier.rememberFocus(memory, "filter/$index").returnToKeyboard(onReturnToKeyboard).layoutProbe("search.filter.$index"),
                tab = true,
            )
        }
    }
}

private const val FIELD_KEY = "field"
private const val FAILED_ACTION_KEY = "failed/action"

/** The results column hands Left or Back to the TV keyboard instead of leaving Search. */
@Composable
private fun Modifier.returnToKeyboard(onReturn: (() -> Unit)?): Modifier {
    val towardsKeyboard = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Key.DirectionRight else Key.DirectionLeft
    return if (onReturn == null) this else onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown && (event.key == towardsKeyboard || event.key == Key.Back || event.key == Key.Escape)) {
        onReturn()
        true
    } else {
        false
    }
}
}

/** A failure action directly above the dock returns Down to its last focused key. */
private fun Modifier.returnDownToKeyboard(onReturn: (() -> Unit)?): Modifier = if (onReturn == null) this else onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
        onReturn()
        true
    } else {
        false
    }
}

/** How many frames a landed search's first result has to compose and take focus. */
private const val FIRST_RESULT_FRAMES = 30

private fun resultKey(result: SearchResultUi): String = "result/${result.key}"

/** The first focusable item reached from the keyboard's right edge. */
internal fun tvSearchFocusTarget(state: SearchUiState): String? =
    state.results.firstOrNull()?.let(::resultKey) ?: state.recentSearches.takeIf { state.phase == SearchPhase.IDLE }?.firstOrNull()?.let { "recent/$it" }

/** Up from the number row prefers the shelf, then filters, then the search field. */
internal fun tvSearchUpTarget(state: SearchUiState): String? =
    tvSearchFocusTarget(state) ?: FAILED_ACTION_KEY.takeIf { state.phase == SearchPhase.FAILED } ?: state.filters.firstOrNull()?.let { "filter/0" } ?: FIELD_KEY

/** Every item in the one TV shelf hands Down to the last focused keyboard key. */
internal fun tvSearchDownReturnsToKeyboard(state: SearchUiState): Boolean = tvSearchFocusTarget(state) != null

/**
 * What the screen shows under the field and chips for [state]'s phase (a search running over results shows in the
 * field). A failure while a server's session has expired says so and offers [signInAgain]; any other offers Retry.
 * A screen reader hears what each search found as it lands, while its focus stays in the field ([landedStatus]).
 */
@Composable
internal fun SearchBody(state: SearchUiState, store: SearchStore, memory: FocusMemory, list: LazyListState, signInAgain: () -> Unit, open: (Route) -> Unit, onReturnToKeyboard: (() -> Unit)? = null) {
    val expired = state.sessionExpired
    when {
        state.phase == SearchPhase.IDLE && state.recentSearches.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(LocalPlezyDimens.current.screenPadding)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(T.search.recentSearches, Modifier.weight(1f))
                    PlezyButton(T.common.clear, store::clearRecent, Modifier.rememberFocus(memory, "recent/clear").returnToKeyboard(onReturnToKeyboard), style = ButtonStyle.TEXT)
                }
            }
            items(state.recentSearches.size, key = { state.recentSearches[it] }) { index ->
                val term = state.recentSearches[index]
                PlezyButton(term, { store.setQuery(term); store.submit() }, Modifier.fillMaxWidth().rememberFocus(memory, "recent/$term").returnToKeyboard(onReturnToKeyboard).layoutProbe("search.recent.$index"), style = ButtonStyle.TEXT)
            }
        }
        state.phase == SearchPhase.IDLE -> EmptyState(T.search.enterTitleActorOrKeyword, title = T.search.searchYourMedia, icon = PlezyIcons.Search)
        state.phase == SearchPhase.FAILED && expired != null -> EmptyState(expired, title = T.search.sessionExpired, icon = PlezyIcons.Lock) {
            PlezyButton(T.connections.signInAgain, signInAgain, Modifier.rememberFocus(memory, FAILED_ACTION_KEY).returnToKeyboard(onReturnToKeyboard).returnDownToKeyboard(onReturnToKeyboard).layoutProbe("search.signInAgain"), style = ButtonStyle.PRIMARY)
        }
        state.phase == SearchPhase.FAILED -> EmptyState(T.explore.searchFailed, icon = PlezyIcons.Error) {
            PlezyButton(T.nav.retry, store::refresh, Modifier.rememberFocus(memory, FAILED_ACTION_KEY).returnToKeyboard(onReturnToKeyboard).returnDownToKeyboard(onReturnToKeyboard).layoutProbe("search.retry"), style = ButtonStyle.PRIMARY, icon = PlezyIcons.Refresh)
        }
        state.phase == SearchPhase.EMPTY -> EmptyState(T.search.tryDifferentTerm, title = T.messages.noResultsFound, icon = PlezyIcons.Search)
        state.results.isEmpty() -> LoadingState()
        else -> {
            val density = LocalAppearance.current.libraryDensity
            ScrimWhileScrolled { list.canScrollBackward }
            LazyColumn(
                Modifier.fillMaxSize().layoutProbe("search.results", reportsFocus = false),
                state = list,
                contentPadding = PaddingValues(
                    start = LocalPlezyDimens.current.screenPadding,
                    end = LocalPlezyDimens.current.screenPadding,
                    top = if (state.filters.isEmpty()) 0.dp else 8.dp,
                    bottom = 16.dp,
                ),
            ) {
                var index = 0
                state.groups.forEachIndexed { groupIndex, group ->
                    group.title?.let { title ->
                        item(key = "group/$title") {
                            SectionTitle(
                                title,
                                Modifier.padding(horizontal = RowInset)
                                    .padding(top = if (groupIndex == 0) 0.dp else LocalPlezyDimens.current.sectionSpacing, bottom = LocalPlezyDimens.current.shelfHeaderGap)
                                    .semantics { heading() }
                                    .layoutProbe("search.group.$groupIndex", reportsFocus = false),
                            )
                        }
                    }
                    val start = index
                    index += group.results.size
                    items(group.results.size, key = { resultKey(group.results[it]) }) { offset ->
                        val result = group.results[offset]
                        val focus = Modifier.rememberFocus(memory, resultKey(result)).returnToKeyboard(onReturnToKeyboard).layoutProbe("search.result.${start + offset}")
                        when (result) {
                            is SearchResultUi.Media -> MediaRow(
                                result.card,
                                onClick = { store.open(result.key) },
                                modifier = focus,
                                density = density,
                                onLongClick = { store.menu(result.key) },
                                source = result.source,
                                backend = result.backend,
                                label = result.label,
                            )
                            is SearchResultUi.Person -> PersonRow(result, focus) { open(result.route) }
                            is SearchResultUi.Request -> RequestRow(result, focus) { store.openRequest(result.key) }
                        }
                    }
                }
            }
        }
    }
    // One node through every phase, its text what the last search found: TalkBack speaks a live region as its text
    // changes, not as it first shows. 1 dp, never drawn: a node with no area isn't given to accessibility.
    val landed = landedStatus(state)
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            if (landed != null) contentDescription = landed
        },
    )
}

/**
 * What a landed search found: how many results, none, the expired sign-in or the failure; null while a search runs
 * (so the next query's answer is said again, even the same one) and before any.
 */
private fun landedStatus(state: SearchUiState): String? = when {
    state.searching -> null
    state.phase == SearchPhase.RESULTS -> T.explore.totalResults(state.results.size, formatCount(state.results.size, T.locale))
    state.phase == SearchPhase.EMPTY -> T.messages.noResultsFound
    state.phase == SearchPhase.FAILED -> state.sessionExpired ?: T.explore.searchFailed
    else -> null
}

/**
 * An actor or director among the results: their round photo in the list's artwork column, their name (two lines),
 * "Actor" or "Director", and their server after its backend's mark when there are several ([SourceLine]). Select or a
 * tap opens their titles.
 */
@Composable
private fun PersonRow(person: SearchResultUi.Person, modifier: Modifier, onClick: () -> Unit) {
    PlezySurface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = listOfNotNull(person.name, person.credit).joinToString(", ") },
        color = Color.Transparent,
        grows = false,
    ) {
        val stacked = largeFontScale()
        val width = rowArtworkWidth(CardShape.POSTER)
        ArtworkRow(
            stacked,
            gap = RowInset,
            artwork = { PersonPhoto(person.image, Modifier.size(width)) },
            modifier = Modifier.padding(RowInset),
            textModifier = Modifier.clearAndSetSemantics {},
        ) {
            val muted = PlezyColors.MutedContent
            val all = if (stacked) Int.MAX_VALUE else null
            Text(
                person.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold).contentDirection(),
                maxLines = all ?: 2,
                overflow = TextOverflow.Ellipsis,
            )
            person.credit?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = all ?: 1) }
            person.source?.let { SourceLine(person.backend, it) }
        }
    }
}

/**
 * Fork: a title the servers don't have, from Seerr: its poster, title and "2024 · Movie". Select or a tap opens its
 * Seerr page, which offers Request.
 */
@Composable
private fun RequestRow(request: SearchResultUi.Request, modifier: Modifier, onClick: () -> Unit) {
    PlezySurface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = listOfNotNull(request.title, request.caption).joinToString(", ") },
        color = Color.Transparent,
        grows = false,
    ) {
        val stacked = largeFontScale()
        val width = rowArtworkWidth(CardShape.POSTER)
        ArtworkRow(
            stacked,
            gap = RowInset,
            artwork = {
                com.edde746.plezy.ui.image.RemoteImage(
                    request.posterUrl,
                    contentDescription = null,
                    modifier = Modifier.width(width).aspectRatio(2f / 3f).clip(MaterialTheme.shapes.small),
                )
            },
            modifier = Modifier.padding(RowInset),
            textModifier = Modifier.clearAndSetSemantics {},
        ) {
            val muted = PlezyColors.MutedContent
            val all = if (stacked) Int.MAX_VALUE else null
            Text(
                request.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold).contentDirection(),
                maxLines = all ?: 2,
                overflow = TextOverflow.Ellipsis,
            )
            request.caption?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = all ?: 1) }
        }
    }
}

/** Fork: local history first, then bounded library genres and a single Seerr trending page. */
@Composable
private fun SearchLanding(app: AppSession, state: SearchUiState, store: SearchStore, memory: FocusMemory, list: LazyListState) {
    val sources by app.catalogSources.collectAsState()
    val profile by app.profileSession.collectAsState()
    val suggestions by androidx.compose.runtime.produceState(com.edde746.plezy.presentation.search.SearchSuggestions(), app, sources.seerr, profile) {
        value = app.searchSuggestions()
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(LocalPlezyDimens.current.screenPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.recentSearches.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(T.search.recentSearches, Modifier.weight(1f))
                    PlezyButton(T.common.clear, store::clearRecent, Modifier.rememberFocus(memory, "recent/clear"), style = ButtonStyle.TEXT)
                }
            }
            items(state.recentSearches.size, key = { "recent/${state.recentSearches[it]}" }) { index ->
                val term = state.recentSearches[index]
                PlezyButton(term, { store.setQuery(term); store.submit() }, Modifier.fillMaxWidth().rememberFocus(memory, "recent/$term").layoutProbe("search.recent.$index"), style = ButtonStyle.TEXT)
            }
        }
        if (suggestions.genres.isNotEmpty()) item {
            ScrollRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(suggestions.genres.size) { index ->
                    val genre = suggestions.genres[index]
                    PlezyChip(genre.title, false, { app.openSearchGenre(genre) }, Modifier.rememberFocus(memory, "genre/${genre.title}"))
                }
            }
        }
        if (suggestions.trending.isNotEmpty()) {
            item { SectionTitle(T.explore.rows.trending) }
        }
        catalogResults(suggestions.trending.map { it.toMediaItem() },
            open = { items, id -> items.catalogItemOf(id)?.let { app.navigator.navigate(Route.CatalogDetail(it)) } },
            openMenu = { _, _ -> },
            result = { Modifier.rememberFocus(memory, "trending/${it.id}") })
        if (state.recentSearches.isEmpty() && suggestions.genres.isEmpty() && suggestions.trending.isEmpty()) item {
            Text(T.search.enterTitleActorOrKeyword, color = PlezyColors.TextMuted)
        }
    }
}
