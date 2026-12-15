package com.edde746.plezy.ui.home

import com.edde746.plezy.playback.*
import dev.edde746.mpv.engine.*
import com.edde746.plezy.presentation.home.TrailerPreviewSource
import java.lang.reflect.Proxy
import kotlin.test.*

/** Fork: fake native boundary verifies silence, first-frame gating and stale callback isolation without media/network. */
class HomePreviewPlayerTest {
    private class Native {
        val calls = mutableListOf<Pair<String, List<Any?>>>()
        var listener: PlayerEngineListener? = null
        var id = 0L
        val engine = Proxy.newProxyInstance(PlayerEngine::class.java.classLoader, arrayOf(PlayerEngine::class.java)) { _, method, args ->
            calls += method.name to args.orEmpty().toList()
            when (method.name) {
                "load" -> ++id
                "setListener" -> { listener = args?.firstOrNull() as? PlayerEngineListener; null }
                else -> null
            }
        } as PlayerEngine
        fun state(id: Long = this.id, frames: Int = 0, eof: Boolean = false) = listener?.onState(
            EngineState(loadId = id, playbackRestarts = frames, eof = eof),
        )
    }

    @Test fun audioIsMutedBeforeLoadAndPreviewCacheIsSmall() {
        val native = Native()
        val player = HomePreviewPlayer(native.engine)
        player.start(TrailerPreviewSource("https://media.invalid/trailer", 60_000), 5.0)
        val beforeLoad = native.calls.takeWhile { it.first != "load" }
        assertTrue("setMuted" to listOf(true) in beforeLoad)
        assertTrue("setVolume" to listOf(0.0) in beforeLoad)
        assertFalse(native.calls.any { it.first == "setMuted" && it.second == listOf(false) })
        val request = native.calls.single { it.first == "load" }.second.single() as LoadRequest
        assertEquals(5.0, request.startSeconds)
        assertEquals(8L shl 20, request.options.demuxerMaxBytes)
        assertEquals(0L, request.options.demuxerMaxBackBytes)
    }

    @Test fun soundIsEnabledAtModerateVolumeBeforeLoad() {
        val native = Native()
        val player = HomePreviewPlayer(native.engine, sound = true)
        player.start(TrailerPreviewSource("https://media.invalid/trailer", null), 0.0)
        val beforeLoad = native.calls.takeWhile { it.first != "load" }
        assertTrue("setMuted" to listOf(false) in beforeLoad)
        assertTrue("setVolume" to listOf(40.0) in beforeLoad)
    }

    @Test fun firstFrameShowsPreviewAndStoppedOrOldLoadsCannotRevealIt() {
        val native = Native()
        val player = HomePreviewPlayer(native.engine)
        val source = TrailerPreviewSource("https://media.invalid/trailer", null)
        player.start(source, 0.0)
        native.state()
        assertFalse(player.ready.value)
        native.state(frames = 1)
        assertTrue(player.ready.value)
        player.stop()
        native.state(frames = 2)
        assertFalse(player.ready.value)
        player.start(source, 0.0)
        val stops = native.calls.count { it.first == "stop" }
        native.state(id = 1, frames = 3, eof = true)
        assertFalse(player.ready.value)
        assertEquals(stops, native.calls.count { it.first == "stop" })
        native.state(frames = 1)
        assertTrue(player.ready.value)
        native.state(frames = 1, eof = true)
        assertFalse(player.ready.value)
        assertEquals(stops + 1, native.calls.count { it.first == "stop" })
        player.release()
        assertNull(native.listener)
        assertEquals("release", native.calls.last().first)
    }
}
