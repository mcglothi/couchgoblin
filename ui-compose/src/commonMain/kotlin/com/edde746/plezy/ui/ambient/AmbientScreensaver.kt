package com.edde746.plezy.ui.ambient

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.format.clockTime
import com.edde746.plezy.image.Artwork
import com.edde746.plezy.image.ImageKind
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.presentation.ambient.AmbientIdle
import com.edde746.plezy.presentation.ambient.ambientItems
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.components.LocalOverlayHost
import com.edde746.plezy.ui.components.SystemBackHandler
import com.edde746.plezy.ui.image.LocalArtworkDisplay
import com.edde746.plezy.ui.image.SizedArtwork
import com.edde746.plezy.ui.components.use24HourClock
import com.edde746.plezy.ui.probe.layoutProbe
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Fork: only browsing can idle; dialogs, playback, backgrounding and profile gates reset the deadline. */
@Composable
internal fun AmbientHost(app: AppSession, content: @Composable () -> Unit) {
    val minutes by remember(app) { app.graph.data.deviceSettings.observe(AppSettings.ambientScreensaverMinutes) }.collectAsState(0)
    val visible by app.graph.visible.collectAsState(true)
    val playback by app.player.collectAsState()
    val music by app.musicMiniPlayer.state.collectAsState()
    val stack by app.navigator.backStack.collectAsState()
    val overlays = LocalOverlayHost.current
    val eligible = visible && playback == null && !music.isPlaying &&
        stack.lastOrNull() != Route.Player && stack.lastOrNull() != Route.NowPlaying &&
        overlays?.blocksAmbient != true
    // Fork: input and playback count as activity for the app lock's idle relock.
    val watching = playback != null || music.isPlaying
    LaunchedEffect(watching) {
        while (isActive && watching) {
            app.libraryLocks.noteActivity()
            delay(30_000)
        }
    }
    AmbientIdleSurface(minutes, eligible, ambient = { AmbientScreensaver(app) }, onActivity = app.libraryLocks::noteActivity, content = content)
}

/** Fork: a preview key handler consumes down, repeats and up together, preserving the browser's current focus. */
@Composable
internal fun AmbientIdleSurface(
    minutes: Int,
    eligible: Boolean,
    ambient: @Composable () -> Unit,
    nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    onActivity: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val idle = remember { AmbientIdle() }
    var showing by remember { mutableStateOf(false) }
    var wakingKey by remember { mutableStateOf<Key?>(null) }
    fun now() = nowMillis()
    LaunchedEffect(minutes, eligible) {
        showing = idle.update(now(), minutes, eligible)
        while (isActive && eligible && minutes > 0) {
            delay(500)
            showing = idle.update(now(), minutes, eligible)
        }
    }
    // Eligibility is also checked during composition: never draw over a newly opened dialog or player.
    val active = showing && eligible && minutes > 0
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        val consumed = idle.activity(now())
        onActivity()
        if (active || consumed || wakingKey == event.key) {
            showing = false
            wakingKey = if (event.type == KeyEventType.KeyUp) null else event.key
            true
        } else false
    }.pointerInput(active) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                idle.activity(now())
                onActivity()
                if (active) {
                    showing = false
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }) {
        Box(Modifier.fillMaxSize().then(if (active) Modifier.clearAndSetSemantics { } else Modifier)) { content() }
        if (active) {
            SystemBackHandler { idle.activity(now()); showing = false }
            ambient()
        }
    }
}

/** Fork: the in-app and Android Dream share the same single-decode, screen-sized renderer and current-profile hubs. */
@Composable
fun AmbientScreensaver(app: AppSession) {
    DisposableEffect(app) {
        app.themeMusic.setScreensaverActive(true)
        onDispose { app.themeMusic.setScreensaverActive(false) }
    }
    val discover by app.discover.collectAsState()
    val home by discover.state.collectAsState()
    val items = remember(home) { ambientItems(home) }
    val slides = remember(items, app) { items.mapNotNull { item ->
        Artwork.of(com.edde746.plezy.model.ServerId.tryParse(item.serverId)?.let(app.servers.store::client), item.heroBackdropPaths.firstOrNull(), ImageKind.ART)?.let { artwork ->
            AmbientSlide(if (item.kind == MediaKind.EPISODE) item.grandparentTitle ?: item.title ?: T.ambient.empty else item.title ?: T.ambient.empty, artwork)
        }
    } }
    AmbientView(slides)
}

internal data class AmbientSlide(val title: String, val artwork: Artwork)

// Fork: the Plezy Amber accent stays recognisable independently of the user's browsing theme.
private val AmbientAmber = Color(com.edde746.plezy.presentation.theme.base16.Base16Defaults.PLEZY_AMBER.palette[10])

/**
 * Fork: a slow dissolve through black releases the outgoing image before decoding the next. A conventional two-image
 * crossfade would retain two full-screen bitmaps. No memory-cache entry or preload survives dismissal.
 */
@Composable
internal fun AmbientView(slides: List<AmbientSlide>) {
    var index by remember(slides) { mutableIntStateOf(0) }
    var drawImage by remember(slides) { mutableStateOf(true) }
    var loaded by remember(slides, index) { mutableStateOf(false) }
    val fade = remember { Animatable(0f) }
    val drift = remember { Animatable(0f) }
    val slide = slides.getOrNull(index)
    val clock24 = use24HourClock()
    var clock by remember { mutableStateOf("") }
    LaunchedEffect(clock24) {
        while (isActive) {
            clock = clockTime(System.currentTimeMillis() / 1000, clock24)
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    LaunchedEffect(loaded, slide) {
        if (loaded) fade.animateTo(1f, tween(1500))
    }
    LaunchedEffect(slides) {
        while (slides.isNotEmpty() && isActive) {
            drift.snapTo(0f)
            drift.animateTo(1f, tween(20_000, easing = LinearEasing))
            fade.animateTo(0f, tween(1500))
            drawImage = false
            // Let AsyncImage leave composition and cancel/release before the next decode starts.
            withFrameNanos { }
            withFrameNanos { }
            index = (index + 1) % slides.size
            loaded = false
            drawImage = true
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().background(Color.Black).layoutProbe("ambient")) {
        val context = LocalPlatformContext.current
        val display = LocalArtworkDisplay.current
        val density = LocalDensity.current.density
        val width = constraints.maxWidth.coerceAtLeast(1)
        val height = constraints.maxHeight.coerceAtLeast(1)
        if (slide != null && drawImage) key(slide, index) {
            val request = remember(slide, display, density, width, height) {
                ImageRequest.Builder(context).data(SizedArtwork(slide.artwork, display, density))
                    .size(width, height).memoryCachePolicy(CachePolicy.DISABLED).crossfade(false).build()
            }
            AsyncImage(request, null, Modifier.fillMaxSize().graphicsLayer {
                alpha = fade.value
                scaleX = 1.04f + drift.value * .04f
                scaleY = scaleX
                translationX = (drift.value - .5f) * size.width * .025f
            }, contentScale = ContentScale.Crop, onSuccess = { loaded = true })
        }
        Box(Modifier.fillMaxSize().background(remember { Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .8f))) }))
        Column(Modifier.align(Alignment.BottomStart).padding(48.dp)) {
            Box(Modifier.width(56.dp).height(3.dp).background(AmbientAmber))
            Spacer(Modifier.height(16.dp))
            Text(slide?.title ?: T.ambient.empty, color = Color.White, style = MaterialTheme.typography.headlineMedium, maxLines = 2)
            Spacer(Modifier.height(8.dp))
            Text(clock, color = AmbientAmber, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
