package com.edde746.plezy

import android.content.Intent
import android.view.KeyEvent
import androidx.media3.common.Player
import com.edde746.plezy.plex.tv.PlexVodDrm
import com.edde746.plezy.plex.tv.PlexVodStream
import java.lang.reflect.Proxy
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fork: exercise the private Android handoff, TV controls and Back without a Widevine device or network stream.
@RunWith(RobolectricTestRunner::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class FreePlexPlayerTest {
    @Test
    fun privateIntentPreservesIndependentMediaAndLicenseHeaders() {
        val context = RuntimeEnvironment.getApplication()
        val stream = PlexVodStream(
            "https://cdn.example/free.mpd", mapOf("X-Media" to "fixture-media"),
            PlexVodDrm("https://vod.provider.plex.tv/library/parts/1-dash/license", mapOf("X-License" to "fixture-license")),
        )
        val intent = FreePlexPlayerActivity.intent(context, stream, "Free Movie")
        assertEquals(FreePlexPlayerActivity::class.java.name, intent.component?.className)
        assertEquals(stream, FreePlexPlayerActivity.streamFrom(intent))
        val info = context.packageManager.getActivityInfo(intent.component!!, 0)
        assertFalse(info.exported)
        assertNull(FreePlexPlayerActivity.streamFrom(Intent()))
    }

    @Test
    fun remoteSeeksAndTogglesPlaybackWithoutDoubleTogglingOnReleaseOrRepeat() {
        val calls = mutableListOf<String>()
        var playing = true
        var state = Player.STATE_READY
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getPlayWhenReady" -> playing
                "getPlaybackState" -> state
                "play", "pause" -> { calls += method.name; playing = method.name == "play"; null }
                "seekBack", "seekForward" -> { calls += method.name; null }
                "seekToDefaultPosition" -> { calls += method.name; state = Player.STATE_READY; null }
                else -> error("Unexpected player method: ${method.name}")
            }
        } as Player
        fun key(code: Int, action: Int = KeyEvent.ACTION_DOWN, repeat: Int = 0) =
            handleFreePlexKey(KeyEvent(0, 0, action, code, repeat), player)

        assertTrue(key(KeyEvent.KEYCODE_DPAD_CENTER))
        assertFalse(playing)
        assertTrue(key(KeyEvent.KEYCODE_DPAD_CENTER, repeat = 1))
        assertTrue(key(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.ACTION_UP))
        assertEquals(listOf("pause"), calls)
        assertTrue(key(KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(playing)
        assertTrue(key(KeyEvent.KEYCODE_DPAD_LEFT))
        assertTrue(key(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(key(KeyEvent.KEYCODE_DPAD_RIGHT, repeat = 1))
        assertTrue(key(KeyEvent.KEYCODE_MEDIA_PAUSE))
        assertTrue(key(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertTrue(key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(listOf("pause", "play", "seekBack", "seekForward", "seekForward", "pause", "play", "pause"), calls)
        assertFalse(key(KeyEvent.KEYCODE_BACK))
        assertFalse(key(KeyEvent.KEYCODE_VOLUME_UP))
        // Center also restarts a finished title, even if playWhenReady remained true at end of stream.
        state = Player.STATE_ENDED
        playing = true
        calls.clear()
        assertTrue(key(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(listOf("seekToDefaultPosition", "play"), calls)
    }

    @Test
    fun backExitsImmediately() {
        val controller = Robolectric.buildActivity(FreePlexPlayerActivity::class.java).create()
        val activity = controller.get()
        activity.onBackPressedDispatcher.onBackPressed()
        assertTrue(activity.isFinishing)
        controller.destroy()
    }
}
