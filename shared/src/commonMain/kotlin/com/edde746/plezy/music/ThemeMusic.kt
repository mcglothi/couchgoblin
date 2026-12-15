package com.edde746.plezy.music

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.log.Log
import dev.edde746.mpv.engine.AudioEvent
import dev.edde746.mpv.engine.AudioMedia
import dev.edde746.mpv.engine.AudioPlayer
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.ThemeMusicVolume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** A server-authorized Plex show-theme stream. */
data class ThemeMusicSource(val url: String, val headers: Map<String, String>)

enum class ThemeMusicStatus { IDLE, PLAYING, FADING_OUT }

/** Pure state used by [themeMusicCommand] and its tests; it knows nothing about mpv or Compose. */
data class ThemeMusicState(val source: ThemeMusicSource? = null, val status: ThemeMusicStatus = ThemeMusicStatus.IDLE)

data class ThemeMusicInput(
    val enabled: Boolean,
    val musicPlaying: Boolean,
    val source: ThemeMusicSource?,
    val foreground: Boolean,
    val screensaverActive: Boolean,
    val playbackActive: Boolean,
)

sealed interface ThemeMusicCommand {
    data class Start(val source: ThemeMusicSource) : ThemeMusicCommand
    data object Stop : ThemeMusicCommand
}

/** Decides whether a detail-page transition starts or fades a theme without doing any I/O. */
fun themeMusicCommand(input: ThemeMusicInput, state: ThemeMusicState): ThemeMusicCommand? {
    val source = input.source
    val allowed = input.enabled && !input.musicPlaying && input.foreground && !input.screensaverActive && !input.playbackActive && source != null
    if (!allowed) return if (state.status == ThemeMusicStatus.IDLE) null else ThemeMusicCommand.Stop
    return if (state.source == source && state.status == ThemeMusicStatus.PLAYING) null else ThemeMusicCommand.Start(source)
}

/** Owns one quiet, looping audio-only player for show and season detail pages. */
class ThemeMusicPlayer(
    private val scope: CoroutineScope,
    private val audioPlayerFactory: () -> AudioPlayer,
    settings: DeviceSettingsRepository,
    music: StateFlow<MusicState>,
    foreground: StateFlow<Boolean>,
    playbackActive: StateFlow<Boolean>,
    private val coordinator: PlaybackCoordinator,
) {
    private val requested = LinkedHashMap<Any, ThemeMusicSource?>()
    private val requestedSource = MutableStateFlow<ThemeMusicSource?>(null)
    private val screensaver = MutableStateFlow(false)
    private var player: AudioPlayer? = null
    private var source: ThemeMusicSource? = null
    private var fade: Job? = null
    /** Fork: reopens the theme at its end (upstream's mpv-engine AudioPlayer has no loop of its own). */
    private var loop: Job? = null
    private var generation = 0L
    private var volume = ThemeMusicVolume.LOW.percent
    private var currentVolume = 0.0
    private var state = ThemeMusicState()

    init {
        scope.launch {
            val configured = combine(
                settings.observe(AppSettings.themeMusic), settings.observe(AppSettings.themeMusicVolume),
            ) { enabled, level -> ThemeMusicConfiguration(enabled, level.percent) }
            val context = combine(
                music,
                foreground,
                playbackActive,
                requestedSource,
                screensaver,
            ) { musicState, appForeground, playing, requestedTheme, saver ->
                ThemeMusicContext(musicState.isPlaying, appForeground, playing, requestedTheme, saver)
            }
            combine(configured, context) { configuration, state ->
                volume = configuration.volume
                ThemeMusicInput(configuration.enabled, state.musicPlaying, state.source, state.foreground, state.screensaverActive, state.playbackActive)
            }.collect { reconcile(it) }
        }
        val stop = { stop() }
        coordinator.stopThemeMusic = stop
    }

    /** A visible detail page contributes its theme; later pages take precedence while they overlap in composition. */
    fun setRequested(owner: Any, source: ThemeMusicSource?) {
        requested[owner] = source
        requestedSource.value = requested.values.lastOrNull { it != null }
    }

    fun clearRequested(owner: Any) {
        requested.remove(owner)
        requestedSource.value = requested.values.lastOrNull { it != null }
    }

    fun setScreensaverActive(active: Boolean) { screensaver.value = active }

    private fun reconcile(input: ThemeMusicInput) {
        when (val command = themeMusicCommand(input, state)) {
            null -> if (state.status == ThemeMusicStatus.PLAYING) scope.launch { setVolume(volume) }
            is ThemeMusicCommand.Start -> start(command.source)
            ThemeMusicCommand.Stop -> stop()
        }
    }

    private fun start(next: ThemeMusicSource) {
        val token = ++generation
        fade?.cancel()
        fade = null
        if (source == next && player?.disposed == false) {
            state = ThemeMusicState(next, ThemeMusicStatus.PLAYING)
            fade = scope.launch { fadeTo(volume, token) }
            return
        }
        val previous = player
        source = next
        state = ThemeMusicState(next, ThemeMusicStatus.PLAYING)
        scope.launch {
            try {
                if (previous != null && !previous.disposed) {
                    fadeTo(0.0, token)
                    if (generation != token) return@launch
                    dispose(previous)
                }
                val fresh = audioPlayerFactory()
                if (generation != token) {
                    dispose(fresh)
                    return@launch
                }
                player = fresh
                loop?.cancel()
                loop = scope.launch {
                    fresh.events.collect { event ->
                        if (event is AudioEvent.Completed && event.completed && player === fresh && !fresh.disposed) {
                            fresh.open(AudioMedia(next.url, next.headers))
                        }
                    }
                }
                fresh.setVolume(0.0)
                currentVolume = 0.0
                fresh.open(AudioMedia(next.url, next.headers))
                if (generation != token) {
                    dispose(fresh)
                    return@launch
                }
                fade = scope.launch { fadeTo(volume, token) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, e) { "Theme music could not start" }
                disposeNow()
            }
        }
    }

    private fun stop() {
        if (state.status == ThemeMusicStatus.IDLE) return
        val token = ++generation
        fade?.cancel()
        state = ThemeMusicState(source, ThemeMusicStatus.FADING_OUT)
        fade = scope.launch {
            try {
                fadeTo(0.0, token)
                if (generation == token) disposeNow()
            } catch (_: CancellationException) {
                // A season replacing its show during the fade resumes the same stream instead of reopening it.
            }
        }
    }

    private suspend fun fadeTo(target: Double, token: Long) {
        val current = currentVolume
        repeat(20) { step ->
            if (generation != token) return
            setVolume(current + (target - current) * (step + 1) / 20.0)
            delay(50)
        }
    }

    private suspend fun setVolume(value: Double) {
        val bounded = value.coerceIn(0.0, 100.0)
        player?.setVolume(bounded)
        currentVolume = bounded
    }

    private suspend fun disposeNow() {
        val old = player
        loop?.cancel()
        loop = null
        player = null
        source = null
        currentVolume = 0.0
        state = ThemeMusicState()
        if (old != null) dispose(old)
    }

    private suspend fun dispose(player: AudioPlayer) {
        try {
            player.stop()
            player.dispose()
        } catch (e: Exception) {
            Log.w(TAG, e) { "Theme music teardown failed" }
        }
    }

    private data class ThemeMusicConfiguration(val enabled: Boolean, val volume: Double)

    private data class ThemeMusicContext(
        val musicPlaying: Boolean,
        val foreground: Boolean,
        val playbackActive: Boolean,
        val source: ThemeMusicSource?,
        val screensaverActive: Boolean,
    )

    private companion object { const val TAG = "ThemeMusic" }
}
