package com.edde746.plezy

import android.content.Intent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class YouTubeLauncherTest {
    @Test
    fun prefersSmartTubeStableOverYouTubeTv() {
        val tried = mutableListOf<Pair<String?, String>>()
        val installed = setOf("org.smarttube.stable", "com.google.android.youtube.tv")
        val ok = YouTubeLauncher.launch("dQw4w9WgXcQ", isTv = true) { intent ->
            tried += intent.`package` to intent.dataString.orEmpty()
            intent.`package` in installed
        }
        assertTrue(ok)
        assertEquals(listOf<Pair<String?, String>>("org.smarttube.stable" to "https://www.youtube.com/watch?v=dQw4w9WgXcQ"), tried)
    }

    @Test
    fun prefersLegacySmartTubePackagesOverYouTubeTv() {
        val tried = mutableListOf<String?>()
        val installed = setOf("com.teamsmart.videomanager.tv", "com.google.android.youtube.tv")
        val ok = YouTubeLauncher.launch("dQw4w9WgXcQ", isTv = true) { intent ->
            tried += intent.`package`
            intent.`package` in installed
        }
        assertTrue(ok)
        assertEquals(
            listOf<String?>("org.smarttube.stable", "org.smarttube.beta", "com.teamsmart.videomanager.tv"),
            tried,
        )
    }

    @Test
    fun fallsBackToYouTubeTvWithWatchUrlWhenSmartTubeAbsent() {
        val tried = mutableListOf<Triple<String?, String?, String?>>()
        val installed = setOf("com.google.android.youtube.tv")
        val ok = YouTubeLauncher.launch("abc_123-XYZ", isTv = true) { intent ->
            tried += Triple(intent.action, intent.`package`, intent.dataString)
            intent.`package` in installed
        }
        assertTrue(ok)
        val matched = tried.last()
        assertEquals(Intent.ACTION_VIEW, matched.first)
        assertEquals("com.google.android.youtube.tv", matched.second)
        assertEquals("https://www.youtube.com/watch?v=abc_123-XYZ", matched.third)
    }

    @Test
    fun returnsFalseWhenNeitherSmartTubeNorYouTubeInstalled() {
        val ok = YouTubeLauncher.launch("dQw4w9WgXcQ", isTv = true) { false }
        assertFalse(ok)
    }

    @Test
    fun rejectsInvalidVideoIdWithoutStartingAnyIntent() {
        var calls = 0
        assertFalse(YouTubeLauncher.launch("https://evil.example/video.mp4", isTv = true) { calls++; true })
        assertFalse(YouTubeLauncher.launch("", isTv = true) { calls++; true })
        assertEquals(0, calls)
    }
}
