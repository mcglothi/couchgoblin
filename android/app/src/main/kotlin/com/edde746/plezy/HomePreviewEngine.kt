package com.edde746.plezy

import android.content.Context
import com.edde746.plezy.data.settings.DeviceSettings
import dev.edde746.mpv.engine.PlayerEngine
import dev.edde746.mpv.engine.android.AndroidSubtitleFonts
import dev.edde746.mpv.engine.android.MpvEngineEvents
import dev.edde746.mpv.engine.android.MpvPlayerEngine
import kotlinx.coroutines.CompletableDeferred

/**
 * Fork: Home's trailer preview on upstream's mpv-engine: the library's engine with the device defaults and
 * [extraOptions] (including optional audio output), outside the playback diagnostics the real player records ([PlezyMpvEngine]).
 * [awaitReleased] returns once a released engine's mpv is terminating, its host's Surfaces already let go
 * ([MpvEngineEvents.onTerminate]); the library offers no later signal (the fork's own engine waited for mpv's close).
 */
internal class HomePreviewEngine private constructor(
    val mpv: MpvPlayerEngine,
    private val terminating: CompletableDeferred<Unit>,
) : PlayerEngine by mpv {
    suspend fun awaitReleased() = terminating.await()

    companion object {
        fun create(
            context: Context,
            tv: Boolean,
            subtitleFonts: AndroidSubtitleFonts?,
            extraOptions: Map<String, String>,
            events: MpvEngineEvents,
        ): HomePreviewEngine {
            val terminating = CompletableDeferred<Unit>()
            val watched = object : MpvEngineEvents by events {
                override fun onTerminate() {
                    terminating.complete(Unit)
                    events.onTerminate()
                }
            }
            val options = PlezyMpvEngine.engineOptions(DeviceSettings.DEFAULT, tv, subtitleFonts, extraOptions, watched)
            return HomePreviewEngine(MpvPlayerEngine(context, options), terminating)
        }
    }
}
