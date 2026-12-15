package com.edde746.plezy.presentation.player

import com.edde746.plezy.input.PlayerCommand
import com.edde746.plezy.input.PlayerMenu
import dev.edde746.mpv.engine.Track
import dev.edde746.mpv.engine.TrackKind
import kotlin.test.*

// Fork: audio-only is per item and changes only the video track.
class AudioOnlyTest {
    private val video = Track(7, TrackKind.VIDEO, null, null, "hevc", selected = true, external = false)

    @Test fun optionDisablesAndRestoresTheSelectedVideoWithoutSeeking() = playerTest {
        playing()
        engineState { it.copy(tracks = listOf(video)) }
        val option = assertNotNull(state.options.firstOrNull { it.label == "Audio only (picture off)" })
        assertFalse(state.audioOnly)
        dispatch(PlayerCommand.OpenMenu(PlayerMenu.OPTIONS))
        dispatch(option.toggle!!)
        assertTrue(state.audioOnly)
        assertNull(state.menu)
        assertTrue(state.keepAwake)
        assertFalse(state.paused)
        assertEquals(listOf<Pair<TrackKind, Long?>>(TrackKind.VIDEO to null), engine.selections)
        position(150.0)
        dispatch(PlayerCommand.EndAudioOnly)
        assertFalse(state.audioOnly)
        assertEquals(listOf(TrackKind.VIDEO to null, TrackKind.VIDEO to 7L), engine.selections)
        assertTrue(engine.seeks.isEmpty())
        assertTrue(state.keepAwake)
    }

    @Test fun nextFileDoesNotInheritPictureOff() = playerTest {
        playing()
        engineState { it.copy(tracks = listOf(video)) }
        dispatch(PlayerCommand.StartAudioOnly)
        engineState { it.copy(loaded = false) }
        assertFalse(state.audioOnly)
        assertEquals(TrackKind.VIDEO to 7L, engine.selections.last())
        playing()
        assertFalse(state.audioOnly)
    }

    @Test fun optionRequiresASelectedVideoTrack() = playerTest {
        playing()
        assertNull(state.options.firstOrNull { it.label == "Audio only (picture off)" })
        dispatch(PlayerCommand.StartAudioOnly)
        assertFalse(state.audioOnly)
        assertTrue(engine.selections.isEmpty())
    }
}
