package com.edde746.plezy.presentation.home

import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext
import kotlin.test.*

/** Fork: virtual time and fake ports only: no server, native decoder, or wall clock. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TrailerPreviewControllerTest {
    private val source = TrailerPreviewSource("https://media.invalid/trailer", 90_000)
    private class Player : TrailerPreviewPlayer {
        val starts = mutableListOf<Pair<TrailerPreviewSource, Double>>()
        var stops = 0
        var releases = 0
        override fun start(source: TrailerPreviewSource, startSeconds: Double) { starts += source to startSeconds }
        override fun stop() { stops++ }
        override fun release() { releases++ }
    }

    @Test fun dwellIsConfigurableAndDoesNotRestartForSameFocus() = runTest {
        for (seconds in listOf(2, 3, 5)) {
            val player = Player()
            val requests = mutableListOf<String>()
            val controller = TrailerPreviewController(backgroundScope, { requests += it; source }, { player }, { true })
            controller.focus("a", seconds)
            runCurrent()
            advanceTimeBy(seconds * 1000L - 1)
            assertTrue(requests.isEmpty())
            controller.focus("a", seconds)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf("a"), requests)
            assertEquals(listOf(source to 5.0), player.starts)
            controller.focus("a", seconds)
            advanceTimeBy(6000)
            assertEquals(1, player.starts.size)
            controller.close()
        }
    }

    @Test fun movingFocusCancelsDwellAndStopsPlayingImmediatelyReusingOnePlayer() = runTest {
        val player = Player()
        var created = 0
        val requests = mutableListOf<String>()
        val controller = TrailerPreviewController(backgroundScope, { requests += it; source }, { created++; player }, { true })
        controller.focus("a")
        advanceTimeBy(2000)
        controller.focus("b")
        advanceTimeBy(3000)
        runCurrent()
        assertEquals(listOf("b"), requests)
        assertSame(player, controller.active.value)
        val stops = player.stops
        controller.focus("c")
        assertNull(controller.active.value)
        assertEquals(stops + 1, player.stops)
        advanceTimeBy(3000)
        runCurrent()
        assertEquals(1, created)
        assertEquals(2, player.starts.size)
        controller.focus(null) // shortcuts/sidebar/description/menu
        assertNull(controller.active.value)
        controller.close()
        assertEquals(1, player.releases)
    }

    @Test fun staleUncancellableResolutionCannotStartOldFocus() = runTest {
        val player = Player()
        val controller = TrailerPreviewController(backgroundScope, {
            if (it == "a") withContext(NonCancellable) { delay(5000) }
            source
        }, { player }, { true })
        controller.focus("a", 2)
        advanceTimeBy(2100)
        controller.focus("b", 2)
        advanceTimeBy(6000)
        runCurrent()
        assertEquals(1, player.starts.size)
        controller.close()
    }

    @Test fun playbackInterruptionCancelsPendingAndLatchesUntilFocusChanges() = runTest {
        val player = Player()
        val controller = TrailerPreviewController(backgroundScope, { source }, { player }, { true })
        controller.focus("a")
        advanceTimeBy(1000)
        controller.interrupt()
        controller.close(resetFocus = false) // a real playback also retires the idle native engine
        controller.focus("a")
        advanceTimeBy(10_000)
        assertTrue(player.starts.isEmpty())
        controller.focus("b")
        advanceTimeBy(3000)
        runCurrent()
        controller.interrupt()
        assertNull(controller.active.value)
        controller.close()
    }

    @Test fun eligibilityIsCheckedBeforeResolutionAndAfterIt() = runTest {
        var allowed = false
        val player = Player()
        var resolves = 0
        val controller = TrailerPreviewController(backgroundScope, { resolves++; delay(1000); source }, { player }, { allowed })
        controller.focus("disabled")
        advanceTimeBy(4000)
        assertEquals(0, resolves)
        allowed = true
        controller.focus("a")
        advanceTimeBy(3100)
        allowed = false // pause, screensaver, reduced effects, leaving Home, music or video
        advanceTimeBy(1000)
        runCurrent()
        assertTrue(player.starts.isEmpty())
        controller.close()
    }

    @Test fun closingHomeReleasesEngineAndCancelsResolution() = runTest {
        val player = Player()
        val controller = TrailerPreviewController(backgroundScope, { source }, { player }, { true })
        controller.focus("a")
        advanceTimeBy(3000)
        runCurrent()
        controller.close()
        controller.close()
        advanceTimeBy(10_000)
        assertNull(controller.active.value)
        assertEquals(1, player.releases)
    }

    @Test fun unavailableOrFailedSourcesKeepBackdropWithoutCreatingPlayer() = runTest {
        var creates = 0
        val controller = TrailerPreviewController(backgroundScope, { if (it == "missing") null else error("offline") }, { creates++; Player() }, { true })
        controller.focus("missing")
        advanceTimeBy(3000)
        runCurrent()
        controller.focus("failed")
        advanceTimeBy(3000)
        runCurrent()
        assertEquals(0, creates)
        assertNull(controller.active.value)
        controller.close()
    }

    @Test fun introOffsetHasStrictFortySecondBoundary() {
        assertEquals(0.0, previewStartSeconds(null))
        assertEquals(0.0, previewStartSeconds(0))
        assertEquals(0.0, previewStartSeconds(39_999))
        assertEquals(0.0, previewStartSeconds(40_000))
        assertEquals(5.0, previewStartSeconds(40_001))
        assertEquals(5.0, previewStartSeconds(120_000))
    }

    @Test fun sourceSelectionOnlyUsesPlexTrailerExtras() {
        fun extra(id: String, type: String, backend: BackendKind = BackendKind.PLEX) = MediaItem(id, backend, MediaKind.CLIP, subtype = type)
        val clip = extra("clip", "clip")
        val interview = extra("interview", "interview")
        val otherServer = extra("other", "trailer", BackendKind.JELLYFIN)
        val trailer = extra("trailer", "trailer")
        assertSame(trailer, selectPreviewTrailer(listOf(clip, interview, otherServer, trailer, extra("second", "trailer"))))
        assertNull(selectPreviewTrailer(listOf(clip, interview, otherServer)))
        assertNull(selectPreviewTrailer(emptyList()))
        val typedTrailer = extra("numeric", "").copy(raw = buildJsonObject { put("extraType", 1) })
        assertSame(typedTrailer, selectPreviewTrailer(listOf(clip, typedTrailer)))
    }
}
