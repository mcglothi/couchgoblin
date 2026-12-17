package com.edde746.plezy.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.input.PlayerCommand
import com.edde746.plezy.input.PlayerMenu
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.browse.MediaCardUi
import com.edde746.plezy.presentation.browse.PlaceholderKind
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.presentation.player.ChapterItem
import com.edde746.plezy.presentation.player.PlayerUiState
import com.edde746.plezy.presentation.player.QueueItem
import com.edde746.plezy.presentation.player.RowSeason
import com.edde746.plezy.presentation.player.SeasonRows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Fork: on TV, D-pad Down from the controls during an episode goes into rows under them: the season's episodes (from
 * the one playing), the show's seasons, related titles; Up comes back through them to the controls.
 */
@OptIn(ExperimentalTestApi::class)
class SeasonRowsTest {
    private val commands = mutableListOf<PlayerCommand>()
    private val episodes = List(6) { episode("ep$it", "Episode ${it + 1}") }
    private val rows = SeasonRows(
        seasons = listOf(RowSeason("s1", "Season 1", selected = false), RowSeason("s2", "Season 2", selected = true), RowSeason("s3", "Season 3", selected = false)),
        episodes = episodes,
        playing = "ep2",
        related = List(4) { MediaCardUi("show$it", "Show $it", "2019", CardShape.POSTER, PlaceholderKind.SHOW, null) },
        loading = false,
        loaded = true,
    )
    private val chapters = listOf(ChapterItem("Opening", "0:00", null, current = true, command = PlayerCommand.SeekToChapter(0)))
    private val queue = listOf(QueueItem("ep2", "Episode 3", "S2E3", null, current = true))

    private fun episode(id: String, title: String) = MediaCardUi(id, title, "E", CardShape.WIDE, PlaceholderKind.EPISODE, null)

    /**
     * The player as the store runs it for these tests: an open menu ([PlayerCommand.OpenMenu]) shows, CloseMenu and
     * Back close it, and every command is recorded.
     */
    private fun ComposeUiTest.episodePlayer(
        probe: PlayerProbe,
        start: SeasonRows? = rows,
        base: PlayerUiState = testPlayerState(),
        queueOverride: List<QueueItem> = queue,
    ): (SeasonRows?) -> Unit {
        var menu by mutableStateOf<PlayerMenu?>(null)
        var shown by mutableStateOf(start)
        player(FormFactor.TV, probe = probe, onCommand = { command ->
            commands += command
            when (command) {
                is PlayerCommand.OpenMenu -> menu = command.menu
                PlayerCommand.CloseMenu, PlayerCommand.Back -> menu = null
                is PlayerCommand.PlayRowEpisode -> menu = null
                else -> Unit
            }
        }) { base.copy(menu = menu, seasonRows = shown, chapters = chapters, queue = queueOverride) }
        settle()
        return { shown = it }
    }

    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(500)
        waitForIdle()
    }

    private fun ComposeUiTest.step(key: Key) {
        press(key)
        settle()
    }

    /** Controls → the episode playing → the selected season → the first related title, and Up back the same way to Play/Pause. */
    @Test
    fun downGoesThroughTheRowsAndUpComesBackToTheControls() = runComposeUiTest {
        val probe = PlayerProbe()
        episodePlayer(probe)
        assertEquals("player.playPause", probe.focused, "the controls come up on Play/Pause")
        assertFalse("player.rows" in probe.bounds, "the rows before Down")

        step(Key.DirectionDown)
        assertEquals(PlayerCommand.OpenMenu(PlayerMenu.SEASON_ROWS), commands.last())
        assertEquals("player.rows.episode.2", probe.focused, "Down lands on the episode playing")
        val playing = probe.bounds.getValue("player.rows.episode.2")
        val row = probe.bounds.getValue("player.rows.episodes")
        assertTrue(playing.left - row.left < playing.width, "the row starts at the episode playing ($playing in $row)")
        assertTrue("player.rows.episode.3" in probe.bounds, "the next episode follows it")
        assertTrue(playing.top > probe.bounds.getValue("player.playPause").bottom, "the rows are below the controls")

        step(Key.DirectionDown)
        assertEquals("player.rows.season.1", probe.focused, "Down lands on the selected season")
        step(Key.DirectionDown)
        assertEquals("player.rows.related.0", probe.focused, "Down reaches the related titles")
        step(Key.DirectionDown)
        assertEquals("player.rows.related.0", probe.focused, "Down stays on the last row")

        step(Key.DirectionUp)
        assertEquals("player.rows.season.1", probe.focused)
        step(Key.DirectionUp)
        assertEquals("player.rows.episode.2", probe.focused)
        step(Key.DirectionUp)
        assertEquals("player.playPause", probe.focused, "Up from the episodes gives focus back to Play/Pause")
        assertEquals(PlayerCommand.CloseMenu, commands.last(), "focus leaving the rows closes them")
        assertFalse("player.rows" in probe.bounds, "the rows are gone")
    }

    /** Left and Right move along a row and stay in it; Up from the seasons comes back to the episode last focused. */
    @Test
    fun sidewaysStaysInARowAndTheEpisodeRowRemembersItsLastEpisode() = runComposeUiTest {
        val probe = PlayerProbe()
        episodePlayer(probe)
        step(Key.DirectionDown)
        step(Key.DirectionRight)
        assertEquals("player.rows.episode.3", probe.focused)
        step(Key.DirectionDown)
        step(Key.DirectionUp)
        assertEquals("player.rows.episode.3", probe.focused, "back to the episode last focused")
        repeat(6) { step(Key.DirectionLeft) }
        assertEquals("player.rows.episode.0", probe.focused, "Left reaches the earlier episodes and stops at the first")
        repeat(8) { step(Key.DirectionRight) }
        assertEquals("player.rows.episode.5", probe.focused, "Right stops at the last episode")
    }

    /** Select plays an episode, picks a season, and opens a related title. */
    @Test
    fun selectInEachRowSendsItsCommand() = runComposeUiTest {
        val probe = PlayerProbe()
        episodePlayer(probe)
        step(Key.DirectionDown)
        step(Key.DirectionDown)
        step(Key.DirectionLeft)
        step(Key.Enter)
        assertEquals(PlayerCommand.SelectRowSeason("s1"), commands.last())
        step(Key.DirectionDown)
        step(Key.DirectionRight)
        step(Key.Enter)
        assertEquals(PlayerCommand.OpenRowTitle("show1"), commands.last())
        step(Key.DirectionUp)
        step(Key.DirectionUp)
        step(Key.Enter)
        assertEquals(PlayerCommand.PlayRowEpisode("ep2"), commands.last())
    }

    /** Back hides the rows and focus goes back to the controls, which stay up. */
    @Test
    fun backHidesTheRows() = runComposeUiTest {
        val probe = PlayerProbe()
        episodePlayer(probe)
        step(Key.DirectionDown)
        step(Key.DirectionDown)
        assertEquals("player.rows.season.1", probe.focused)
        step(Key.Back)
        assertTrue(PlayerCommand.Back in commands)
        assertFalse("player.rows" in probe.bounds, "the rows are gone")
        assertEquals("player.playPause", probe.focused)
    }

    /** While the season loads, Down lands on the row's loading card; the episode playing takes focus once it comes. */
    @Test
    fun focusWaitsOnTheLoadingCardForTheEpisodes() = runComposeUiTest {
        val probe = PlayerProbe()
        val show = episodePlayer(probe, start = SeasonRows())
        step(Key.DirectionDown)
        assertEquals("player.rows.loading", probe.focused)
        show(rows)
        settle()
        assertEquals("player.rows.episode.2", probe.focused, "the episode playing takes focus as the episodes come")
    }

    /**
     * With season rows, Down opens them in the chapters and queue page's place: the Chapters button comes back to the
     * row (its page is no longer under Down) and the Queue button stays out (the rows replace it).
     */
    @Test
    fun theRowsReplaceTheChaptersAndQueuePage() = runComposeUiTest {
        val probe = PlayerProbe()
        episodePlayer(probe)
        assertTrue("player.chapters" in probe.bounds, "the Chapters button")
        assertFalse("player.queue" in probe.bounds, "the Queue button")
        step(Key.DirectionDown)
        assertFalse(PlayerCommand.OpenMenu(PlayerMenu.CONTENT_STRIP) in commands)
        assertFalse("player.menu" in probe.bounds, "no sheet opens for the rows")
    }

    /** An episode played from a longer queue (a playlist, a shuffle) keeps the Queue button: the rows show the show, not the queue. */
    @Test
    fun aLongerQueueKeepsItsButton() = runComposeUiTest {
        val probe = PlayerProbe()
        val playlist = List(3) { QueueItem("q$it", "Item $it", null, null, current = it == 0) }
        episodePlayer(probe, base = testPlayerState().copy(queue = playlist), queueOverride = playlist)
        assertTrue("player.queue" in probe.bounds, "the Queue button")
    }

    /** Without season rows (a movie) Down opens the chapters and queue page as before. */
    @Test
    fun withoutSeasonRowsDownOpensTheChaptersAndQueue() = runComposeUiTest {
        val probe = PlayerProbe()
        episodePlayer(probe, start = null)
        step(Key.DirectionDown)
        assertEquals(PlayerCommand.OpenMenu(PlayerMenu.CONTENT_STRIP), commands.first())
    }
}
