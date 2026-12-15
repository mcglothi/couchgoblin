package com.edde746.plezy.presentation.youtube

import com.edde746.plezy.servers.childScope
import com.edde746.plezy.strings.T
import com.edde746.plezy.youtube.YouTubeClient
import com.edde746.plezy.youtube.YouTubeVideo
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Fork: Whether the YouTube tab is showing trending videos or search results. */
enum class YouTubeMode { TRENDING, SEARCH }

/** Fork: Current load phase of the YouTube tab. */
enum class YouTubePhase { LOADING, LOADED, EMPTY, FAILED }

/** Fork: Immutable UI state for the YouTube tab. */
data class YouTubeUiState(
    val mode: YouTubeMode = YouTubeMode.TRENDING,
    val query: String = "",
    val instanceUrl: String = YouTubeClient.DEFAULT_INSTANCE_URL,
    val phase: YouTubePhase = YouTubePhase.LOADING,
    val videos: List<YouTubeVideo> = emptyList(),
    val error: String? = null,
    val searching: Boolean = false,
)

/**
 * Fork: Store for the YouTube browse/search destination.
 * Loads trending videos from the configured public Piped/Invidious instance, supports debounced and submitted search,
 * handles instance failures gracefully, and hands playback off via [openVideo] without embedding or downloading streams.
 */
class YouTubeStore(
    private val loadTrending: suspend (instanceUrl: String) -> List<YouTubeVideo>,
    private val searchVideos: suspend (instanceUrl: String, query: String) -> List<YouTubeVideo>,
    instanceUrlFlow: Flow<String>,
    private val openVideo: (videoId: String) -> Boolean,
    parentScope: CoroutineScope,
    private val debounceMs: Long = 450L,
) {
    private val scope = parentScope.childScope()
    private val mutableState = MutableStateFlow(YouTubeUiState())
    val state: StateFlow<YouTubeUiState> = mutableState.asStateFlow()

    private val mutableMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: Flow<String> = mutableMessages.asSharedFlow()

    private val mutableFocusFirstResult = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val focusFirstResult: Flow<Unit> = mutableFocusFirstResult.asSharedFlow()

    private var cachedTrending: List<YouTubeVideo>? = null
    private var debounceJob: Job? = null
    private var loadJob: Job? = null
    private var requestToken = 0

    init {
        scope.launch {
            instanceUrlFlow
                .map { YouTubeClient.normalizeInstanceUrl(it) ?: YouTubeClient.DEFAULT_INSTANCE_URL }
                .distinctUntilChanged()
                .collect { url ->
                    cachedTrending = null
                    mutableState.value = mutableState.value.copy(instanceUrl = url)
                    val trimmed = mutableState.value.query.trim()
                    if (trimmed.isNotEmpty() && mutableState.value.mode == YouTubeMode.SEARCH) {
                        runSearch(trimmed, focusResult = false)
                    } else {
                        runTrending()
                    }
                }
        }
    }

    /** Updates the search query; clearing returns to cached Trending, typing triggers a debounced search. */
    fun setQuery(text: String) {
        if (text == mutableState.value.query) return
        debounceJob?.cancel()
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            showTrending(query = text)
            return
        }
        mutableState.value = mutableState.value.copy(query = text)
        debounceJob = scope.launch {
            delay(debounceMs)
            runSearch(trimmed, focusResult = false)
        }
    }

    /** Runs the current search query immediately and moves focus to the first result when loaded. */
    fun submit() {
        debounceJob?.cancel()
        val trimmed = mutableState.value.query.trim()
        if (trimmed.isEmpty()) {
            clearSearch()
            return
        }
        runSearch(trimmed, focusResult = true)
    }

    /** Clears the search query and returns to Trending (using cached trending videos if available). */
    fun clearSearch() {
        debounceJob?.cancel()
        showTrending(query = "")
    }

    /** Reloads the currently shown Trending feed or Search results from the configured instance. */
    fun refresh() {
        debounceJob?.cancel()
        val current = mutableState.value
        val trimmed = current.query.trim()
        if (current.mode == YouTubeMode.SEARCH && trimmed.isNotEmpty()) {
            runSearch(trimmed, focusResult = false)
        } else {
            cachedTrending = null
            runTrending()
        }
    }

    /** Hands off playback of [video] to SmartTube, YouTube, or the desktop browser; notifies if no app can handle it. */
    fun selectVideo(video: YouTubeVideo) {
        if (!openVideo(video.videoId)) {
            mutableMessages.tryEmit(T.youtube.noPlayerApp)
        }
    }

    fun close() {
        scope.cancel()
    }

    private fun showTrending(query: String) {
        loadJob?.cancel()
        val cached = cachedTrending
        if (cached != null) {
            mutableState.value = mutableState.value.copy(
                mode = YouTubeMode.TRENDING,
                query = query,
                phase = if (cached.isEmpty()) YouTubePhase.EMPTY else YouTubePhase.LOADED,
                videos = cached,
                error = null,
                searching = false,
            )
        } else {
            mutableState.value = mutableState.value.copy(
                mode = YouTubeMode.TRENDING,
                query = query,
                searching = false,
            )
            runTrending()
        }
    }

    private fun runTrending() {
        loadJob?.cancel()
        val token = ++requestToken
        val instance = mutableState.value.instanceUrl
        mutableState.value = mutableState.value.copy(
            mode = YouTubeMode.TRENDING,
            phase = YouTubePhase.LOADING,
            error = null,
            searching = false,
        )
        loadJob = scope.launch {
            try {
                val videos = loadTrending(instance)
                if (token != requestToken) return@launch
                cachedTrending = videos
                mutableState.value = mutableState.value.copy(
                    mode = YouTubeMode.TRENDING,
                    phase = if (videos.isEmpty()) YouTubePhase.EMPTY else YouTubePhase.LOADED,
                    videos = videos,
                    error = null,
                    searching = false,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (token != requestToken) return@launch
                mutableState.value = mutableState.value.copy(
                    mode = YouTubeMode.TRENDING,
                    phase = YouTubePhase.FAILED,
                    videos = emptyList(),
                    error = T.youtube.instanceError(displayHost(instance)),
                    searching = false,
                )
            }
        }
    }

    private fun runSearch(query: String, focusResult: Boolean) {
        loadJob?.cancel()
        val token = ++requestToken
        val instance = mutableState.value.instanceUrl
        val keepPrevious = mutableState.value.mode == YouTubeMode.SEARCH && mutableState.value.videos.isNotEmpty()
        mutableState.value = mutableState.value.copy(
            mode = YouTubeMode.SEARCH,
            phase = if (keepPrevious) mutableState.value.phase else YouTubePhase.LOADING,
            error = null,
            searching = true,
        )
        loadJob = scope.launch {
            try {
                val videos = searchVideos(instance, query)
                if (token != requestToken) return@launch
                mutableState.value = mutableState.value.copy(
                    mode = YouTubeMode.SEARCH,
                    phase = if (videos.isEmpty()) YouTubePhase.EMPTY else YouTubePhase.LOADED,
                    videos = videos,
                    error = null,
                    searching = false,
                )
                if (focusResult && videos.isNotEmpty()) {
                    mutableFocusFirstResult.tryEmit(Unit)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (token != requestToken) return@launch
                mutableState.value = mutableState.value.copy(
                    mode = YouTubeMode.SEARCH,
                    phase = YouTubePhase.FAILED,
                    videos = emptyList(),
                    error = T.youtube.instanceError(displayHost(instance)),
                    searching = false,
                )
            }
        }
    }

    private fun displayHost(url: String): String = try {
        Url(url).host.ifBlank { url }
    } catch (_: Exception) {
        url
    }
}
