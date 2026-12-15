package com.edde746.plezy.presentation.youtube

import com.edde746.plezy.presentation.navigation.NavigationTabs
import com.edde746.plezy.presentation.navigation.SidebarLayout
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.strings.T
import com.edde746.plezy.youtube.YouTubeApiException
import com.edde746.plezy.youtube.YouTubeVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeStoreTest {
    private val sampleTrending = listOf(
        YouTubeVideo("trend000001", "Trending One", "Channel A", "https://example.com/1.jpg", 185),
    )
    private val sampleSearch = listOf(
        YouTubeVideo("search00001", "Search Hit", "Channel B", "https://example.com/2.jpg", 420),
    )

    @Test
    fun settingDefaultsOffAndNavigationRespectsIt() {
        assertFalse(AppSettings.showYouTubeTab.default)
        // Fork: YouTube API instance defaults to Automatic (blank string) and accepts empty or valid URLs.
        assertEquals("", AppSettings.youTubeInstanceUrl.default)
        AppSettings.validate(AppSettings.youTubeInstanceUrl, "")
        AppSettings.validate(AppSettings.youTubeInstanceUrl, "https://inv.nadeko.net")
        assertTrue(TopLevelDestination.YOUTUBE !in NavigationTabs.visible(offline = false, hasExplore = true, hasLiveTv = false, downloads = true))
        assertTrue(TopLevelDestination.YOUTUBE in NavigationTabs.visible(offline = false, hasExplore = true, hasLiveTv = false, downloads = true, hasYouTube = true))
        assertTrue(TopLevelDestination.YOUTUBE !in NavigationTabs.visible(offline = true, hasExplore = true, hasLiveTv = false, downloads = true, hasYouTube = true))
        val legacy = SidebarLayout.legacy(emptyList(), emptyList(), showExplore = true, showDownloads = true, mediaManager = false)
        assertFalse(legacy.first { it.id == SidebarLayout.YOUTUBE }.visible)
    }

    @Test
    fun loadsTrendingThenSearchesAndClearsBackToCachedTrending() = runTest {
        var trendingCalls = 0
        val queries = mutableListOf<String>()
        val instance = MutableStateFlow("https://pipedapi.kavin.rocks")
        val store = YouTubeStore(
            loadTrending = { trendingCalls++; sampleTrending },
            searchVideos = { _, q -> queries += q; sampleSearch },
            instanceUrlFlow = instance,
            openVideo = { true },
            parentScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            debounceMs = 100L,
        )
        advanceUntilIdle()
        assertEquals(1, trendingCalls)
        assertEquals(YouTubeMode.TRENDING, store.state.value.mode)
        assertEquals(YouTubePhase.LOADED, store.state.value.phase)
        assertEquals(sampleTrending, store.state.value.videos)

        store.setQuery("shield tv")
        store.submit()
        advanceUntilIdle()
        assertEquals(listOf("shield tv"), queries)
        assertEquals(YouTubeMode.SEARCH, store.state.value.mode)
        assertEquals(YouTubePhase.LOADED, store.state.value.phase)
        assertEquals(sampleSearch, store.state.value.videos)

        store.clearSearch()
        advanceUntilIdle()
        assertEquals(1, trendingCalls)
        assertEquals(YouTubeMode.TRENDING, store.state.value.mode)
        assertEquals(sampleTrending, store.state.value.videos)
        store.close()
    }

    @Test
    fun handlesInstanceFailureGracefullyAndRecoversOnRefresh() = runTest {
        var shouldFail = true
        val instance = MutableStateFlow("https://broken.example")
        val store = YouTubeStore(
            loadTrending = { url ->
                if (shouldFail) throw YouTubeApiException(url, "503")
                sampleTrending
            },
            searchVideos = { _, _ -> emptyList() },
            instanceUrlFlow = instance,
            openVideo = { true },
            parentScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        )
        advanceUntilIdle()
        assertEquals(YouTubePhase.FAILED, store.state.value.phase)
        assertNotNull(store.state.value.error)
        assertEquals(T.youtube.allInstancesError, store.state.value.error)

        shouldFail = false
        store.refresh()
        advanceUntilIdle()
        assertEquals(YouTubePhase.LOADED, store.state.value.phase)
        assertEquals(sampleTrending, store.state.value.videos)
        store.close()
    }

    @Test
    fun changingInstanceUrlReloadsVideos() = runTest {
        val loadedFrom = mutableListOf<String>()
        val instance = MutableStateFlow("https://first.example")
        val store = YouTubeStore(
            loadTrending = { url -> loadedFrom += url; sampleTrending },
            searchVideos = { _, _ -> emptyList() },
            instanceUrlFlow = instance,
            openVideo = { true },
            parentScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        )
        advanceUntilIdle()
        assertEquals(listOf("https://first.example"), loadedFrom)

        instance.value = "https://second.example"
        advanceUntilIdle()
        assertEquals(listOf("https://first.example", "https://second.example"), loadedFrom)
        assertEquals("https://second.example", store.state.value.instanceUrl)
        store.close()
    }

    @Test
    fun selectVideoHandsOffOrEmitsInstallMessageWhenNoAppFound() = runTest {
        val opened = mutableListOf<String>()
        var canOpen = false
        val store = YouTubeStore(
            loadTrending = { sampleTrending },
            searchVideos = { _, _ -> emptyList() },
            instanceUrlFlow = MutableStateFlow("https://pipedapi.kavin.rocks"),
            openVideo = { id -> opened += id; canOpen },
            parentScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        )
        advanceUntilIdle()

        var notice: String? = null
        val collectJob = launch { notice = store.messages.first() }
        advanceTimeBy(1)
        store.selectVideo(sampleTrending.first())
        advanceUntilIdle()
        collectJob.cancel()

        assertEquals(listOf("trend000001"), opened)
        assertEquals(T.youtube.noPlayerApp, notice)

        canOpen = true
        store.selectVideo(sampleTrending.first())
        advanceUntilIdle()
        assertEquals(listOf("trend000001", "trend000001"), opened)
        store.close()
    }
}
