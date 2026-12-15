package com.edde746.plezy.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.MaterialTheme
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.playback.*
import dev.edde746.mpv.engine.*
import com.edde746.plezy.presentation.home.*
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import com.edde746.plezy.ui.components.LocalAppVisible
import dev.edde746.focus.LocalScreenFocus
import com.edde746.plezy.ui.image.LocalArtworkDisplay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async

/** Fork: UI-only native adapter; no playback reports, audio focus, OS controls, display switches or keep-awake. */
internal class HomePreviewPlayer(val engine: PlayerEngine, private val sound: Boolean = false, private val awaitNativeRelease: suspend () -> Unit = {}) : TrailerPreviewPlayer {
    val ready = MutableStateFlow(false)
    private val lock = Any()
    private var loadId: Long? = null
    private var running = false
    init {
        engine.setMuted(!sound)
        engine.setVolume(if (sound) 40.0 else 0.0)
        engine.setListener(object : PlayerEngineListener {
            override fun onState(state: EngineState) = synchronized(lock) {
                if (!running || state.loadId != loadId) return@synchronized
                ready.value = state.playbackRestarts > 0 && state.error == null && !state.eof
                if (state.error != null || state.eof) stop()
            }
        })
    }
    override fun start(source: TrailerPreviewSource, startSeconds: Double) = synchronized(lock) {
        ready.value = false
        running = true
        engine.setMuted(!sound)
        loadId = engine.load(LoadRequest(
            source.url,
            // Fork: tiny fixed cache, hardware decode, no user shaders or expensive playback filters.
            PlaybackOptions(HardwareDecoder.ANDROID.hwdec, 8L shl 20, 0, cacheAutomatic = false),
            startSeconds = startSeconds,
        ))
        engine.setPaused(false)
    }
    override fun stop() = synchronized(lock) {
        running = false
        loadId = null
        ready.value = false
        engine.stop()
    }
    override suspend fun awaitReleased() = awaitNativeRelease()
    override fun release() {
        stop()
        engine.setListener(null)
        engine.release()
    }
}

/** Fork: records actual card focus, separately from the hero's sticky last-focused artwork. */
internal class HomeTrailerPreview(val controller: TrailerPreviewController, private val retirePlayer: (Boolean) -> Unit) {
    fun retire(resetFocus: Boolean = true) = retirePlayer(resetFocus)
    var focused by mutableStateOf<String?>(null)
    var delay = 3
    private var focusedToken: String? = null
    fun focus(token: String, key: String) {
        // The same title can occur in several shelves: each physical focus move starts a fresh dwell.
        if (focusedToken != token) controller.focus(null)
        focusedToken = token
        focused = key
        controller.focus(key, delay)
    }
    fun blur(token: String) {
        if (focusedToken != token) return
        focusedToken = null
        focused = null
        controller.focus(null)
    }
}

@Composable
internal fun rememberHomeTrailerPreview(app: AppSession): HomeTrailerPreview {
    val platform = LocalPlezyPlatform.current
    val scope = rememberCoroutineScope()
    val settings = app.graph.data.deviceSettings
    val enabled by remember(settings) { settings.observe(AppSettings.homeTrailerPreviews) }.collectAsState(false)
    val sound by remember(settings) { settings.observe(AppSettings.homeTrailerPreviewSound) }.collectAsState(false)
    val delay by remember(settings) { settings.observe(AppSettings.homePreviewDelay) }.collectAsState(3)
    val foreground by app.graph.foreground.collectAsState()
    val playback by app.player.collectAsState()
    val music by app.music.state.collectAsState()
    val screen = LocalScreenFocus.current
    val onView = screen?.onView?.invoke() ?: true
    val visible = LocalAppVisible.current && platform.windowVisible && platform.homePreviewResumed && LocalWindowInfo.current.isWindowFocused
    val appearance by app.appearance.collectAsState()
    val permitted = enabled && appearance.homeFocusInfo && !LocalArtworkDisplay.current.reduced &&
        appearance.tv && foreground && visible && onView &&
        playback == null && music.currentTrack == null
    val dbgApp = LocalAppVisible.current
    val dbgFocused = LocalWindowInfo.current.isWindowFocused
    val dbgReduced = LocalArtworkDisplay.current.reduced
    androidx.compose.runtime.LaunchedEffect(permitted) {
        com.edde746.plezy.presentation.home.trailerLog(
            "permitted=$permitted enabled=$enabled details=${appearance.homeFocusInfo} tv=${appearance.tv} fg=$foreground " +
                "visible=$visible(app=$dbgApp win=${platform.windowVisible} resumed=${platform.homePreviewResumed} focused=$dbgFocused) reduced=$dbgReduced onView=$onView playback=${playback != null} music=${music.currentTrack != null}",
        )
    }
    val canStart by rememberUpdatedState(permitted)
    // Fork: one controller for Home's lifetime. Keying it on the sound setting rebuilt it when the setting's first value
    // arrived (false → stored true), leaving the posters wired to the old one, so no trailer ever started.
    val soundNow by rememberUpdatedState(sound)
    val preview = remember(app, platform) {
        val controller = TrailerPreviewController(scope, app::homePreviewSource,
            { platform.createHomePreview(soundNow)?.let { engine -> HomePreviewPlayer(engine, soundNow) { platform.awaitHomePreviewReleased(engine) } } },
            { canStart && app.graph.foreground.value && app.homePreviewIdle })
        val retire = { resetFocus: Boolean ->
            controller.close(resetFocus)?.let { player ->
                app.graph.playbackCoordinator.retiringHomePreview(app.graph.scope.async { player.awaitReleased() })
            }
            Unit
        }
        HomeTrailerPreview(controller, retire)
    }
    SideEffect {
        preview.delay = delay
        if (!permitted) preview.retire()
        else preview.controller.focus(preview.focused, delay)
    }
    DisposableEffect(preview, app) {
        val stop: () -> Unit = {
            preview.controller.interrupt()
            preview.retire(resetFocus = false)
        }
        app.graph.playbackCoordinator.stopHomePreview = stop
        onDispose {
            if (app.graph.playbackCoordinator.stopHomePreview === stop) app.graph.playbackCoordinator.stopHomePreview = null
            preview.retire()
        }
    }
    return preview
}

/**
 * Fork: fade the opaque backdrop away over the native video plane only after its first frame. SurfaceView alpha
 * cannot crossfade below Android 14; fading the Compose artwork above it works on older TVs as well.
 */
@Composable
internal fun HomeTrailerPreviewBackdrop(preview: HomeTrailerPreview?, backdrop: @Composable () -> Unit) {
    val active by preview?.controller?.active?.collectAsState() ?: remember { mutableStateOf(null) }
    val player = active as? HomePreviewPlayer
    val ready by player?.ready?.collectAsState() ?: remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (ready) 1f else 0f, tween(400), label = "homeTrailer")
    val background = MaterialTheme.colorScheme.background
    val across = remember(background) { Brush.horizontalGradient(listOf(background, background.copy(alpha = 0.08f))) }
    val down = remember(background) { Brush.verticalGradient(listOf(background.copy(alpha = 0.08f), background)) }
    Box(Modifier.fillMaxSize()) {
        if (player != null) LocalPlezyPlatform.current.HomePreviewSurface(player.engine, Modifier.fillMaxSize())
        // Removing a preview restores the backdrop in the same frame, without a fade through an unloaded surface.
        Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = if (player == null) 1f else 1f - alpha }.background(background)) { backdrop() }
        if (player != null) {
            Box(Modifier.fillMaxSize().background(across))
            Box(Modifier.fillMaxSize().background(down))
        }
    }
}
