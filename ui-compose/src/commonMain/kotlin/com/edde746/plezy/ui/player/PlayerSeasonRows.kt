package com.edde746.plezy.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEnterExitScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.edde746.plezy.input.PlayerCommand
import com.edde746.plezy.presentation.player.SeasonRows
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.adaptive.LocalWindowSize
import com.edde746.plezy.ui.components.PlezyChip
import com.edde746.plezy.ui.components.PosterCard
import com.edde746.plezy.ui.focus.enterOnSelected
import com.edde746.plezy.ui.focus.tvRow
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.PlezyColors
import dev.edde746.focus.focusRing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Fork: an episode's rows under the TV controls ([com.edde746.plezy.input.PlayerMenu.SEASON_ROWS], D-pad Down from
 * the controls' button row), top to bottom:
 * - the selected season's episodes, the row starting at the one playing, with the ones after it to its right (Left
 *   reaches the earlier ones); each card its thumbnail, number and title and its watched mark or progress. A pick plays
 *   it ([PlayerCommand.PlayRowEpisode]).
 * - the show's seasons as chips, the selected one filled; a pick fills the episode row with its episodes
 *   ([PlayerCommand.SelectRowSeason]).
 * - titles related to the show; a pick leaves the player for its detail page ([PlayerCommand.OpenRowTitle]).
 *
 * Focus opens on the episode playing (or, while the season loads, on the row's loading card, then the episode once it
 * comes). Down and Up move a row at a time, each move into a row landing on its selected element: the episode last
 * focused (else the one playing), the selected season, the first related title. Up from the episode row gives focus
 * back to Play/Pause ([playPause]); focus leaving the rows by any way closes them ([PlayerCommand.CloseMenu]), as
 * Back does. Left and Right stay in a row. The rows scroll up into view under the controls as focus goes down them,
 * within [MAX_SHARE] of the player's height.
 *
 * Harness names: `player.rows`, `player.rows.episodes` (the row), `player.rows.episode.<i>`, `player.rows.loading`,
 * `player.rows.seasons`, `player.rows.season.<i>`, `player.rows.related`, `player.rows.related.<i>`.
 */
@Composable
internal fun SeasonRowsPanel(rows: SeasonRows, playPause: FocusRequester, onCommand: (PlayerCommand) -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    val current by rememberUpdatedState(rows)
    val loadingCard = remember { FocusRequester() }
    var loadingFocused by remember { mutableStateOf(false) }
    var lastEpisode by remember { mutableStateOf<String?>(null) }
    var hasFocus by remember { mutableStateOf(false) }

    val episodes = rows.episodes
    val seasons = rows.seasons
    val related = rows.related
    val episodeList = rememberLazyListState(initialFirstVisibleItemIndex = startIndex(rows))
    val seasonList = rememberLazyListState(initialFirstVisibleItemIndex = seasons.indexOfFirst { it.selected }.coerceAtLeast(0))
    val relatedList = rememberLazyListState()

    // The episode a move into the row lands on: the one last focused in this season, else the one playing, else the first.
    fun episodeTarget(): Int? {
        val shown = current.episodes
        if (shown.isEmpty()) return null
        return shown.indexOfFirst { it.id == lastEpisode }.takeIf { it >= 0 }
            ?: shown.indexOfFirst { it.id == current.playing }.takeIf { it >= 0 }
            ?: 0
    }
    fun focusEpisodes(): Boolean {
        val index = episodeTarget() ?: return loadingCard.requestFocus()
        return requester(current.episodes[index].id).requestFocus()
    }
    fun seasonTarget(): Int? = current.seasons.indexOfFirst { it.selected }.takeIf { it >= 0 } ?: current.seasons.indices.firstOrNull()
    fun focusSeasons(): Boolean = seasonTarget()?.let { requester(seasonKey(current.seasons[it].id)).requestFocus() } == true
    fun focusRelated(): Boolean = current.related.firstOrNull()?.let { requester(relatedKey(it.id)).requestFocus() } == true

    // Focus comes to the episode row as the rows open, and to the episode once the season's episodes arrive while it
    // waited on the loading card.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        focusEpisodes()
    }
    val hasEpisodes = episodes.isNotEmpty()
    val season = rows.selectedSeason?.id
    LaunchedEffect(hasEpisodes, season) {
        if (!hasEpisodes) return@LaunchedEffect
        lastEpisode = lastEpisode.takeIf { key -> episodes.any { it.id == key } }
        episodeList.scrollToItem(startIndex(rows))
        if (loadingFocused) {
            withFrameNanos { }
            focusEpisodes()
        }
    }

    val episodeView = remember { BringIntoViewRequester() }
    val seasonView = remember { BringIntoViewRequester() }
    val relatedView = remember { BringIntoViewRequester() }
    val maxHeight = LocalWindowSize.current.value.height * MAX_SHARE
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .layoutProbe("player.rows", reportsFocus = false)
            .onFocusChanged {
                // Focus gone from the rows (taken elsewhere): they close. A move between rows passes through no focus
                // for a moment, so the rows close only if focus is still out of them a frame later.
                val lost = hasFocus && !it.hasFocus
                hasFocus = it.hasFocus
                if (lost) {
                    scope.launch {
                        withFrameNanos { }
                        if (!hasFocus) onCommand(PlayerCommand.CloseMenu)
                    }
                }
            }
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RowHeader(listOfNotNull(T.libraries.groupings.episodes, rows.selectedSeason?.title).joinToString(" · "))
        PanelRow(
            list = episodeList,
            view = episodeView,
            scope = scope,
            probe = "player.rows.episodes",
            up = {
                hasFocus = false
                playPause.requestFocus()
                onCommand(PlayerCommand.CloseMenu)
            },
            down = { if (!focusSeasons() && !focusRelated()) cancelFocusChange() },
            enter = { enterOnSelected(scope, ::focusEpisodes, episodeTarget()) { episodeList.scrollToItem(it) } },
        ) {
            itemsIndexed(episodes, key = { _, card -> card.id }) { index, card ->
                PosterCard(
                    card,
                    onClick = { onCommand(PlayerCommand.PlayRowEpisode(card.id)) },
                    modifier = Modifier
                        .focusRequester(requester(card.id))
                        .onFocusChanged { if (it.hasFocus) lastEpisode = card.id }
                        .layoutProbe("player.rows.episode.$index"),
                    width = EPISODE_WIDTH,
                )
            }
            // While the episodes load; and after, until focus has moved off it onto the episode playing (a focused
            // element taken away would drop focus out of the rows). Last, so the episodes' indices are the row's.
            if (episodes.isEmpty() || loadingFocused) {
                item(key = "loading") {
                    LoadingCard(
                        if (rows.loading) T.common.loading else T.messages.episodesLoadFailed,
                        Modifier
                            .focusRequester(loadingCard)
                            .onFocusChanged { loadingFocused = it.isFocused }
                            .layoutProbe("player.rows.loading"),
                    )
                }
            }
        }
        if (seasons.isNotEmpty()) {
            RowHeader(T.libraries.groupings.seasons)
            PanelRow(
                list = seasonList,
                view = seasonView,
                scope = scope,
                probe = "player.rows.seasons",
                up = { focusEpisodes() },
                down = { if (!focusRelated()) cancelFocusChange() },
                enter = { enterOnSelected(scope, ::focusSeasons, seasonTarget()) { seasonList.scrollToItem(it) } },
            ) {
                itemsIndexed(seasons, key = { _, s -> s.id }) { index, s ->
                    PlezyChip(
                        s.title,
                        selected = s.selected,
                        onClick = { onCommand(PlayerCommand.SelectRowSeason(s.id)) },
                        modifier = Modifier.focusRequester(requester(seasonKey(s.id))).layoutProbe("player.rows.season.$index"),
                        tab = true,
                    )
                }
            }
        }
        if (related.isNotEmpty()) {
            RowHeader(T.discover.moreLikeThis)
            PanelRow(
                list = relatedList,
                view = relatedView,
                scope = scope,
                probe = "player.rows.related",
                up = { if (!focusSeasons()) focusEpisodes() },
                down = { cancelFocusChange() },
                enter = { enterOnSelected(scope, ::focusRelated, 0) { relatedList.scrollToItem(it) } },
            ) {
                itemsIndexed(related, key = { _, card -> card.id }) { index, card ->
                    PosterCard(
                        card,
                        onClick = { onCommand(PlayerCommand.OpenRowTitle(card.id)) },
                        modifier = Modifier.focusRequester(requester(relatedKey(card.id))).layoutProbe("player.rows.related.$index"),
                        width = RELATED_WIDTH,
                    )
                }
            }
        }
    }
}

/** Where the episode row starts: at the episode playing, else at its first. */
private fun startIndex(rows: SeasonRows): Int = rows.episodes.indexOfFirst { it.id == rows.playing }.coerceAtLeast(0)

private fun seasonKey(id: String) = "season:$id"

private fun relatedKey(id: String) = "related:$id"

/**
 * One of the rows: Left and Right stay in it, Up and Down go where [up] and [down] put focus, a move into it lands
 * where [enter] does; it scrolls into view ([view]) as it takes focus.
 */
@Composable
private fun PanelRow(
    list: LazyListState,
    view: BringIntoViewRequester,
    scope: CoroutineScope,
    probe: String,
    up: FocusEnterExitScope.() -> Unit,
    down: FocusEnterExitScope.() -> Unit,
    enter: FocusEnterExitScope.() -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    LazyRow(
        Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(view)
            .onFocusChanged { if (it.hasFocus) scope.launch { view.bringIntoView() } }
            .layoutProbe(probe, reportsFocus = false)
            .tvRow(toNavigation = false, up = up, down = down, enter = enter),
        state = list,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
        content = content,
    )
}

@Composable
private fun RowHeader(text: String) {
    Text(text, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelLarge, color = PlezyColors.TextMuted, maxLines = 1)
}

/**
 * The episode row's card while its episodes load ([text]: "Loading…"), or where they failed to: focusable, so a move
 * into the row has somewhere to land.
 */
@Composable
private fun LoadingCard(text: String, modifier: Modifier) {
    Box(
        modifier
            .size(EPISODE_WIDTH, EPISODE_WIDTH * 9 / 16)
            .focusRing(MaterialTheme.shapes.medium)
            .background(PlezyColors.SurfaceHigh, MaterialTheme.shapes.medium)
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = PlezyColors.TextMuted)
    }
}

private val EPISODE_WIDTH = 200.dp
private val RELATED_WIDTH = 112.dp

/** The rows' greatest height, as a share of the player's. */
private const val MAX_SHARE = 0.55f
