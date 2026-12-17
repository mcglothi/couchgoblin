package com.edde746.plezy.presentation.player

import com.edde746.plezy.presentation.browse.MediaCardUi

/**
 * Fork: what a TV's D-pad Down from the controls shows during an episode, in rows under them
 * ([com.edde746.plezy.input.PlayerMenu.SEASON_ROWS]): the selected season's [episodes], the show's [seasons] (a pick
 * fills the episode row with that season's) and titles [related] to the show (a pick opens its detail page).
 *
 * @param playing the card id of the episode playing, where [episodes] holds it: the row starts there.
 * @param loading the episode row's episodes are on their way (the first load, or a season just picked).
 * @param loaded the rows were asked for: nothing more to load until another item plays.
 */
data class SeasonRows(
    val seasons: List<RowSeason> = emptyList(),
    val episodes: List<MediaCardUi> = emptyList(),
    val playing: String? = null,
    val related: List<MediaCardUi> = emptyList(),
    val loading: Boolean = true,
    val loaded: Boolean = false,
) {
    /** The season whose episodes the episode row holds. */
    val selectedSeason: RowSeason? get() = seasons.firstOrNull { it.selected }
}

/** A season of the show, as the season row's chip: its [title] ("Season 2", "Specials"), [selected] while it is shown. */
data class RowSeason(val id: String, val title: String, val selected: Boolean)
