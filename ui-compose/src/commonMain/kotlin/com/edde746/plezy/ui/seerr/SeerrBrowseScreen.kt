package com.edde746.plezy.ui.seerr

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.presentation.explore.toCatalogCard
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.seerr.SeerrBrowseChoice
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.*
import com.edde746.plezy.ui.focus.*
import dev.edde746.focus.*
import com.edde746.plezy.ui.theme.LocalPlezyDimens

/** Fork: Seerr discovery, one paged feed at a time; a card opens the existing detail and request flow. */
@Composable
internal fun SeerrBrowseScreen(app: AppSession) {
    val sources by app.catalogSources.collectAsState()
    val store = remember(app, sources.seerr) { app.seerrBrowse() }
    if (store == null) {
        EmptyState(T.settings.searchSeerrDescription)
        return
    }
    val state by store.state.collectAsState()
    LaunchedEffect(store) { store.more() }
    val memory = rememberFocusMemory()
    val list = rememberLazyGridState()
    val choices = listOf(
        SeerrBrowseChoice("trending", T.explore.rows.trending),
        SeerrBrowseChoice("movies", T.explore.rows.popularMovies),
        SeerrBrowseChoice("tv", T.explore.rows.popularShows),
        SeerrBrowseChoice("upcomingMovies", T.explore.rows.upcomingMovies),
        SeerrBrowseChoice("upcomingTv", T.explore.rows.upcomingShows),
    )
    val movieGenres = listOf(28 to T.seerrBrowse.action, 35 to T.seerrBrowse.comedy, 18 to T.seerrBrowse.drama, 27 to T.seerrBrowse.horror, 878 to T.seerrBrowse.scifi, 16 to T.seerrBrowse.animation)
    val tvGenres = listOf(10759 to T.seerrBrowse.action, 35 to T.seerrBrowse.comedy, 18 to T.seerrBrowse.drama, 10765 to T.seerrBrowse.scifi, 16 to T.seerrBrowse.animation)
    val genres = movieGenres.map { (id, title) -> SeerrBrowseChoice("movieGenre$id", "${T.seerrBrowse.movies} · $title", true, "genre", id) } +
        tvGenres.map { (id, title) -> SeerrBrowseChoice("tvGenre$id", "${T.seerrBrowse.tv} · $title", false, "genre", id) }
    // TMDB company/network ids, as used by Seerr's own discover endpoints.
    val studios = listOf(2 to "Disney", 3 to "Pixar", 174 to "Warner Bros.", 33 to "Universal", 4 to "Paramount", 420 to "Marvel Studios")
        .map { (id, title) -> SeerrBrowseChoice("studio$id", title, true, "studio", id) }
    val networks = listOf(213 to "Netflix", 49 to "HBO", 2739 to "Disney+", 1024 to "Amazon", 2552 to "Apple TV+", 19 to "FOX")
        .map { (id, title) -> SeerrBrowseChoice("network$id", title, false, "network", id) }
    var menu by remember { mutableStateOf<List<SeerrBrowseChoice>?>(null) }
    var menuTitle by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        ScrollRow(contentPadding = PaddingValues(horizontal = LocalPlezyDimens.current.screenPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(choices.size) { index ->
                val choice = choices[index]
                PlezyChip(choice.title, state.choice.key == choice.key, { store.select(choice); list.requestScrollToItem(0) }, Modifier.rememberFocus(memory, "feed/${choice.key}"))
            }
            item { PlezyChip(T.seerrBrowse.genres, state.choice.filter == "genre", { menuTitle = T.seerrBrowse.genres; menu = genres }, Modifier.rememberFocus(memory, "genres")) }
            item { PlezyChip(T.seerrBrowse.studios, state.choice.filter == "studio", { menuTitle = T.seerrBrowse.studios; menu = studios }, Modifier.rememberFocus(memory, "studios")) }
            item { PlezyChip(T.seerrBrowse.networks, state.choice.filter == "network", { menuTitle = T.seerrBrowse.networks; menu = networks }, Modifier.rememberFocus(memory, "networks")) }
        }
        TextHeader(state.choice.title)
        val error = state.error
        if (error != null && state.items.isEmpty()) ErrorState(error, onRetry = store::more)
        else if (state.loading && state.items.isEmpty()) LoadingState()
        else if (state.items.isEmpty()) EmptyState(T.messages.noResultsFound)
        else {
            val itemsById = remember(state.items) { state.items.associateBy { it.toMediaItem().id } }
            val cards = remember(state.items) { state.items.mapNotNull { it.toMediaItem().toCatalogCard(300, 0) } }
            Box(Modifier.weight(1f)) {
                MediaGrid(cards.size, cards::getOrNull, CardShape.POSTER,
                    PaddingValues(horizontal = LocalPlezyDimens.current.screenPadding, vertical = 12.dp), state = list,
                    onClick = { card -> itemsById[card.id]?.let { app.navigator.navigate(Route.CatalogDetail(it)) } },
                    cardModifier = { _, card -> Modifier.rememberFocus(memory, card.id) })
            }
            if (error != null) TextHeader(error)
            if (state.hasMore) PlezyButton(if (state.loading) T.common.loading else if (error != null) T.common.retry else T.seerrBrowse.loadMore, store::more, Modifier.rememberFocus(memory, "loadMore"))
        }
    }
    menu?.let { options ->
        ChoiceMenu(true, { menu = null }, menuTitle, options.map { MenuChoice(it.title, it.key == state.choice.key) },
            { index -> store.select(options[index]); list.requestScrollToItem(0) }, probe = "seerrBrowse.filter")
    }
    RestoreFocus(memory, ready = true, fallback = "feed/trending")
}

/** Fork: names the selected feed without adding a focus stop before the cards. */
@Composable
private fun TextHeader(title: String) {
    androidx.compose.material3.Text(title, Modifier.padding(horizontal = LocalPlezyDimens.current.screenPadding, vertical = 12.dp), style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
}
