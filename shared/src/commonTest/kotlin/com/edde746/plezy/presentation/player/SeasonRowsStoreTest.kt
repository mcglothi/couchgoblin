package com.edde746.plezy.presentation.player

import com.edde746.plezy.input.InputEvent
import com.edde746.plezy.input.InputKey
import com.edde746.plezy.input.InputProfile
import com.edde746.plezy.input.PlayerCommand
import com.edde746.plezy.input.PlayerMenu
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** Fork: the season rows under the TV controls, as the store runs them. */
class SeasonRowsStoreTest {
    private val rows = SeasonRows(seasons = listOf(RowSeason("s1", "Season 1", selected = true)), loading = false, loaded = true)

    /** While the rows are open the controls' auto-hide doesn't fire, keys or none; closing them restarts it. */
    @Test
    fun theRowsHoldTheControlsUp() = playerTest(InputProfile.TV) {
        playing()
        sessionInfo { it.copy(seasonRows = rows) }
        dispatch(PlayerCommand.ShowControls)
        dispatch(PlayerCommand.OpenMenu(PlayerMenu.SEASON_ROWS))
        assertEquals(PlayerMenu.SEASON_ROWS, state.menu)
        advance(2.minutes)
        assertTrue(state.controlsVisible, "past the auto-hide delay with no key")
        input(InputEvent.ControlFocus(onControl = true))
        press(InputKey.RIGHT)
        advance(2.minutes)
        assertTrue(state.controlsVisible, "past it after a move along a row")
        assertEquals(PlayerMenu.SEASON_ROWS, state.menu)
        dispatch(PlayerCommand.CloseMenu)
        advance(4999.milliseconds)
        assertTrue(state.controlsVisible)
        advance(1.milliseconds)
        assertFalse(state.controlsVisible, "closed, the controls hide on their timer again")
    }

    /** Back closes the rows and leaves the controls up. */
    @Test
    fun backClosesTheRows() = playerTest(InputProfile.TV) {
        playing()
        sessionInfo { it.copy(seasonRows = rows) }
        dispatch(PlayerCommand.ShowControls)
        dispatch(PlayerCommand.OpenMenu(PlayerMenu.SEASON_ROWS))
        dispatch(PlayerCommand.Back)
        assertNull(state.menu)
        assertTrue(state.controlsVisible)
    }

    /** On TV the rows load as the controls come up; their picks go to the session; an episode's pick closes them. */
    @Test
    fun theRowsLoadAndTheirPicksReachTheSession() = playerTest(InputProfile.TV) {
        playing()
        sessionInfo { it.copy(seasonRows = SeasonRows()) }
        dispatch(PlayerCommand.ShowControls)
        assertTrue("load rows" in session.actions, "the controls coming up load the rows")
        dispatch(PlayerCommand.OpenMenu(PlayerMenu.SEASON_ROWS))
        dispatch(PlayerCommand.SelectRowSeason("s2"))
        dispatch(PlayerCommand.PlayRowEpisode("ep4"))
        assertTrue(session.actions.containsAll(listOf("season s2", "row episode ep4")), "${session.actions}")
        assertNull(state.menu)
    }

    /** Without rows (a movie) the menu doesn't open. */
    @Test
    fun withoutRowsTheMenuDoesntOpen() = playerTest(InputProfile.TV) {
        playing()
        dispatch(PlayerCommand.ShowControls)
        dispatch(PlayerCommand.OpenMenu(PlayerMenu.SEASON_ROWS))
        assertNull(state.menu)
    }
}
