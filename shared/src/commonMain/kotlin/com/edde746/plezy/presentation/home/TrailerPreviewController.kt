package com.edde746.plezy.presentation.home

import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Fork: Home previews never use browser watch URLs or the normal playback session (progress/OS controls). */
data class TrailerPreviewSource(val url: String, val durationMs: Long?)

/** Fork: A preview unloads its file on focus loss, retaining just one idle engine until Home leaves. */
interface TrailerPreviewPlayer {
    fun start(source: TrailerPreviewSource, startSeconds: Double)
    fun stop()
    fun release()
    suspend fun awaitReleased() {}
}

/** Fork: Plex's trailer extra wins; clips, interviews and external provider watch pages are never previews. */
fun selectPreviewTrailer(extras: List<MediaItem>): MediaItem? = extras.firstOrNull {
    it.backend == BackendKind.PLEX && (it.subtype.equals("trailer", ignoreCase = true) ||
        (it.raw?.get("extraType") as? JsonPrimitive)?.intOrNull == 1)
}

/** Fork: Short/unknown trailers retain their opening; longer ones skip the rating/studio card. */
fun previewStartSeconds(durationMs: Long?): Double = if (durationMs != null && durationMs > 40_000) 5.0 else 0.0

/**
 * Fork: Main-thread, cancellable dwell controller. Rechecks eligibility after every suspension; even an uncooperative
 * resolver cannot start an old focus. Interrupt latches until focus changes, so playback handoff cannot restart it.
 */
class TrailerPreviewController(
    private val scope: CoroutineScope,
    private val resolve: suspend (String) -> TrailerPreviewSource?,
    private val createPlayer: () -> TrailerPreviewPlayer?,
    private val allowed: () -> Boolean,
) {
    private var player: TrailerPreviewPlayer? = null
    private var pending: Job? = null
    private var target: Pair<String?, Int>? = null
    private var generation = 0
    private val mutableActive = MutableStateFlow<TrailerPreviewPlayer?>(null)
    val active = mutableActive.asStateFlow()

    fun focus(key: String?, delaySeconds: Int = 3) {
        val next = key to delaySeconds
        if (target == next) return
        cancel()
        target = next
        if (key == null) return
        trailerLog("focus $key allowed=${allowed()}")
        if (!allowed()) {
            target = null // eligibility may change while this same card retains focus
            return
        }
        val ticket = generation
        pending = scope.launch {
            try {
                delay((delaySeconds.takeIf { it in listOf(2, 3, 5) } ?: 3) * 1000L)
                if (!allowed()) return@launch trailerLog("dwell done, no longer allowed")
                val source = resolve(key) ?: return@launch trailerLog("no trailer for $key")
                coroutineContext.ensureActive()
                if (ticket != generation || !allowed()) return@launch
                val engine = player ?: createPlayer()?.also { player = it } ?: return@launch trailerLog("no preview engine")
                trailerLog("start ${source.url.substringBefore('?').takeLast(60)}")
                mutableActive.value = engine
                engine.start(source, previewStartSeconds(source.durationMs))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                trailerLog("failed: $e")
                // Missing/inaccessible extras and failed loads silently retain the backdrop, without retry loops.
                if (ticket == generation) cancel()
            }
        }
    }

    /** Unload immediately, before another playback creates a decoder. Does not reset the dwell latch. */
    fun interrupt() = cancel()

    private fun cancel() {
        generation++
        pending?.cancel()
        pending = null
        mutableActive.value = null
        player?.stop()
    }

    fun close(resetFocus: Boolean = true): TrailerPreviewPlayer? {
        cancel()
        val retired = player
        player = null
        if (resetFocus) target = null
        retired?.release()
        return retired
    }
}

/** Fork: diagnostics for Home trailer previews (stdout reaches logcat as System.out on Android). */
fun trailerLog(message: String) = println("CGTrailer: $message")
