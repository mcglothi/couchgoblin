package com.edde746.plezy.ui.youtube

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.youtube.YouTubePhase
import com.edde746.plezy.presentation.youtube.YouTubeStore
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.TestDesktop
import com.edde746.plezy.ui.TvFrame
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import com.edde746.plezy.ui.app.PlezyPlatform
import com.edde746.plezy.youtube.YouTubeApiException
import com.edde746.plezy.youtube.YouTubeVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class YouTubeScreenTest {
    private val videos = listOf(
        YouTubeVideo("vid00000001", "Shield TV Setup Guide", "Living Room Tech", null, 212, publishedText = "2 days ago"),
        YouTubeVideo("vid00000002", "24/7 Lo-Fi Stream", "Chill Radio", null, null, isLive = true),
    )

    @Test
    fun rendersTrendingCardsAndHandsOffOnClick() = runComposeUiTest {
        val opened = mutableListOf<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val desktop = TestDesktop(Files.createTempDirectory("yt-ui").toString())
        val platform = object : PlezyPlatform by desktop { override val formFactor = FormFactor.TV }
        val store = YouTubeStore(
            loadTrending = { videos },
            searchVideos = { _, _ -> emptyList() },
            instanceUrlFlow = MutableStateFlow("https://pipedapi.kavin.rocks"),
            openVideo = { id -> opened += id; true },
            parentScope = scope,
        )
        try {
            setContent {
                val state by store.state.collectAsState()
                CompositionLocalProvider(LocalPlezyPlatform provides platform) {
                    TvFrame {
                        YouTubeScreenContent(state = state, store = store)
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { store.state.value.phase == YouTubePhase.LOADED }
            onNodeWithText("Shield TV Setup Guide").assertIsDisplayed()
            onNodeWithText("Living Room Tech · 2 days ago").assertIsDisplayed()
            onNodeWithText("3:32").assertIsDisplayed()
            onNodeWithText(T.youtube.live).assertIsDisplayed()

            onNodeWithTag("youtube-card-vid00000001").performClick()
            waitForIdle()
            assertEquals(listOf("vid00000001"), opened)
        } finally {
            store.close()
            scope.cancel()
        }
    }

    @Test
    fun showsInstanceErrorAndRecoversOnRetry() = runComposeUiTest {
        var shouldFail = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val desktop = TestDesktop(Files.createTempDirectory("yt-err").toString())
        val platform = object : PlezyPlatform by desktop { override val formFactor = FormFactor.TV }
        val store = YouTubeStore(
            loadTrending = { url ->
                if (shouldFail) throw YouTubeApiException(url, "503")
                videos
            },
            searchVideos = { _, _ -> emptyList() },
            instanceUrlFlow = MutableStateFlow("https://down.example"),
            openVideo = { true },
            parentScope = scope,
        )
        try {
            setContent {
                val state by store.state.collectAsState()
                CompositionLocalProvider(LocalPlezyPlatform provides platform) {
                    TvFrame {
                        YouTubeScreenContent(state = state, store = store)
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { store.state.value.phase == YouTubePhase.FAILED }
            // Fork: show the all-instances error after failover is exhausted.
            onNodeWithText(T.youtube.allInstancesError).assertIsDisplayed()
            onNodeWithText(T.youtube.instanceErrorHint).assertIsDisplayed()

            shouldFail = false
            onNodeWithText(T.nav.retry).performClick()
            waitUntil(timeoutMillis = 5000) { store.state.value.phase == YouTubePhase.LOADED }
            onNodeWithText("Shield TV Setup Guide").assertIsDisplayed()
        } finally {
            store.close()
            scope.cancel()
        }
    }

    @Test
    fun showsToastWhenNoPlayerAppInstalled() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val desktop = TestDesktop(Files.createTempDirectory("yt-noapp").toString())
        val platform = object : PlezyPlatform by desktop { override val formFactor = FormFactor.TV }
        val store = YouTubeStore(
            loadTrending = { videos },
            searchVideos = { _, _ -> emptyList() },
            instanceUrlFlow = MutableStateFlow("https://pipedapi.kavin.rocks"),
            openVideo = { false },
            parentScope = scope,
        )
        try {
            setContent {
                val state by store.state.collectAsState()
                var toast by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(store) { store.messages.collect { toast = it } }
                CompositionLocalProvider(LocalPlezyPlatform provides platform) {
                    TvFrame {
                        YouTubeScreenContent(state = state, store = store, toast = toast, onToastShown = { toast = null })
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { store.state.value.phase == YouTubePhase.LOADED }
            onNodeWithTag("youtube-card-vid00000001").performClick()
            waitForIdle()
            onNodeWithText(T.youtube.noPlayerApp).assertIsDisplayed()
        } finally {
            store.close()
            scope.cancel()
        }
    }
}
