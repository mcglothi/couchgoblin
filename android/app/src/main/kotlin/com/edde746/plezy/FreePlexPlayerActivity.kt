package com.edde746.plezy

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.ui.PlayerView
import com.edde746.plezy.plex.tv.PlexVodDrm
import com.edde746.plezy.plex.tv.PlexVodStream
import com.edde746.plezy.strings.T

// Fork: Android's Widevine player for Free on Plex only. No PlaybackSession, timeline or history reporting.
@UnstableApi
class FreePlexPlayerActivity : ComponentActivity() {
    private lateinit var view: PlayerView
    private var player: ExoPlayer? = null
    private var position = 0L
    private var playWhenReady = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        position = savedInstanceState?.getLong(POSITION) ?: 0L
        playWhenReady = savedInstanceState?.getBoolean(PLAYING) ?: true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        view = (layoutInflater.inflate(R.layout.free_plex_player, null) as PlayerView).apply {
            setBackgroundColor(Color.BLACK)
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setShowNextButton(false)
            setShowPreviousButton(false)
            controllerShowTimeoutMs = 3_000
            setErrorMessageProvider { android.util.Pair(0, T.freePlex.unavailable) }
        }
        setContentView(view)
        view.requestFocus()
        onBackPressedDispatcher.addCallback(this) { finish() }
    }

    override fun onStart() {
        super.onStart()
        val stream = streamFrom(intent) ?: run { finish(); return }
        val drm = stream.drm ?: run { finish(); return }
        // Separate HTTP factories keep license headers off manifests/segments and media headers off licenses.
        val licenseHttp = DefaultHttpDataSource.Factory()
        val callback = HttpMediaDrmCallback(drm.licenseUrl, true, licenseHttp).apply {
            drm.headers.forEach { (name, value) -> setKeyRequestProperty(name, value) }
        }
        val drmManager = DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
            .setMultiSession(true)
            .build(callback)
        val mediaHttp = DefaultHttpDataSource.Factory().setDefaultRequestProperties(stream.headers)
        val source = DashMediaSource.Factory(mediaHttp)
            .setDrmSessionManagerProvider { drmManager }
            .createMediaSource(
                MediaItem.Builder()
                    .setUri(stream.url)
                    .setMimeType(MimeTypes.APPLICATION_MPD)
                    .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(intent.getStringExtra(TITLE)).build())
                    .setDrmConfiguration(MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID).build())
                    .build(),
            )
        player = ExoPlayer.Builder(this).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build().also { exo ->
            view.player = exo
            exo.setAudioAttributes(AudioAttributes.DEFAULT, true)
            exo.setHandleAudioBecomingNoisy(true)
            exo.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    // Exception messages/causes can contain signed URLs and tokens. Log only the Media3 error code.
                    android.util.Log.d(TAG, "Playback failed: ${error.errorCodeName}")
                }
            })
            exo.setMediaSource(source)
            exo.seekTo(position)
            exo.playWhenReady = playWhenReady
            exo.prepare()
        }
    }

    override fun onStop() {
        player?.let {
            position = it.currentPosition
            playWhenReady = it.playWhenReady
            view.player = null
            it.release()
        }
        player = null
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(POSITION, player?.currentPosition ?: position)
        outState.putBoolean(PLAYING, player?.playWhenReady ?: playWhenReady)
        super.onSaveInstanceState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val exo = player
        if (exo != null && handleFreePlexKey(event, exo)) {
            view.showController()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        private const val TAG = "CGFreePlex"
        private const val URL = "freePlex.url"
        private const val HEADERS = "freePlex.headers"
        private const val LICENSE_URL = "freePlex.licenseUrl"
        private const val LICENSE_HEADERS = "freePlex.licenseHeaders"
        private const val TITLE = "freePlex.title"
        private const val POSITION = "freePlex.position"
        private const val PLAYING = "freePlex.playing"

        // Explicit, non-exported activity: credentials stay inside the app and never enter an external player intent.
        internal fun intent(context: Context, stream: PlexVodStream, title: String?): Intent {
            val drm = requireNotNull(stream.drm)
            return Intent(context, FreePlexPlayerActivity::class.java).apply {
                putExtra(URL, stream.url)
                putExtra(HEADERS, stream.headers.asBundle())
                putExtra(LICENSE_URL, drm.licenseUrl)
                putExtra(LICENSE_HEADERS, drm.headers.asBundle())
                putExtra(TITLE, title)
            }
        }

        internal fun streamFrom(intent: Intent): PlexVodStream? {
            val url = intent.getStringExtra(URL) ?: return null
            val license = intent.getStringExtra(LICENSE_URL) ?: return null
            return PlexVodStream(url, intent.getBundleExtra(HEADERS).asHeaders(), PlexVodDrm(license, intent.getBundleExtra(LICENSE_HEADERS).asHeaders()))
        }

        private fun Map<String, String>.asBundle() = Bundle().also { bundle -> forEach { (k, v) -> bundle.putString(k, v) } }
        private fun Bundle?.asHeaders(): Map<String, String> = this?.let { bundle ->
            bundle.keySet().mapNotNull { key -> bundle.getString(key)?.let { key to it } }.toMap()
        }.orEmpty()
    }
}

// Fork: remote controls work even while PlayerView's controller is hidden; holding Left/Right repeats ten-second seeks.
internal fun handleFreePlexKey(event: KeyEvent, player: Player): Boolean {
    val key = event.keyCode
    if (key !in FREE_PLEX_KEYS) return false
    if (event.action != KeyEvent.ACTION_DOWN) return true
    if (event.repeatCount > 0 && key !in FREE_PLEX_SEEK_KEYS) return true
    fun play() {
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
    }
    when (key) {
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> player.seekBack()
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekForward()
        KeyEvent.KEYCODE_MEDIA_PLAY -> play()
        KeyEvent.KEYCODE_MEDIA_PAUSE -> player.pause()
        else -> if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause() else play()
    }
    return true
}

private val FREE_PLEX_SEEK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
private val FREE_PLEX_KEYS = FREE_PLEX_SEEK_KEYS + setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE)
