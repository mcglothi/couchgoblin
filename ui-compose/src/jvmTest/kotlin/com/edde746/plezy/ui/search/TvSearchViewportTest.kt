package com.edde746.plezy.ui.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.edde746.plezy.app.AppBootstrap
import com.edde746.plezy.app.AppSession
import com.edde746.plezy.app.BuildFlavor
import com.edde746.plezy.app.SystemInputs
import com.edde746.plezy.data.DatabaseFactory
import com.edde746.plezy.model.*
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.search.SearchStore
import com.edde746.plezy.presentation.theme.AppearanceSettings
import com.edde746.plezy.servers.SearchAggregationResult
import com.edde746.plezy.settings.TvKeyboardSize
import com.edde746.plezy.ui.TestDesktop
import com.edde746.plezy.ui.TestMain
import com.edde746.plezy.ui.TvFrame
import com.edde746.plezy.ui.card
import com.edde746.plezy.ui.app.PlezyPlatform
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import dev.edde746.focus.rememberFocusMemory
import kotlinx.coroutines.*
import java.nio.file.Files
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class TvSearchViewportTest {
    @Test fun compactKeyboardLeavesAWholeResultVisible() = runComposeUiTest {
        TestMain.install()
        SystemInputs.report(listOf("en"), region = null, captions = false, audioDescriptions = false)
        AppBootstrap.local(DatabaseFactory.inMemory(), BuildFlavor.SIDELOADED, "test").use { boot ->
            val desktop = TestDesktop(Files.createTempDirectory("search").toString())
            val platform = object : PlezyPlatform by desktop { override val formFactor = FormFactor.TV }
            val app = runBlocking(TestMain.dispatcher) { AppSession(boot.graph, platform, TopLevelDestination.HOME) }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val item = MediaItem(id = "m1", backend = BackendKind.JELLYFIN, kind = MediaKind.MOVIE, title = "Dune", serverId = "a", libraryId = "1")
            val store = SearchStore(testSearchDeps { query, _ ->
                SearchAggregationResult(rankSearchHits(listOf(SearchHit.Media(item)), query, 100), listOf(item), emptyList(), setOf(ServerId("a")), emptySet(), emptySet())
            }, scope)
            try {
                setContent {
                    val state by store.state.collectAsState()
                    TvFrame(settings = AppearanceSettings(tvKeyboardSize = TvKeyboardSize.COMPACT)) {
                        Box(Modifier.requiredSize(960.dp, 540.dp)) {
                            CompositionLocalProvider(LocalPlezyPlatform provides platform) {
                                TvSearchScreen(app, state, store, rememberFocusMemory(), rememberLazyListState(), Modifier)
                            }
                        }
                    }
                }
                store.setQuery("Dune")
                store.submit()
                waitUntil(timeoutMillis = 5000) { store.state.value.results.isNotEmpty() }
                val wholeCard = onNodeWithTag("tv-search-result-${store.state.value.results.first().key}", useUnmergedTree = true).fetchSemanticsNode()
                assertTrue(wholeCard.boundsInRoot.height >= wholeCard.size.height, "card is clipped: ${wholeCard.boundsInRoot} vs ${wholeCard.size}")
                val node = onNode(card("Dune")).fetchSemanticsNode()
                val bounds = node.boundsInRoot
                assertTrue(bounds.height >= node.size.height, "result is clipped: $bounds vs ${node.size}")
                assertTrue(bounds.bottom <= 540f, "result extends below viewport: $bounds")
            } finally {
                scope.cancel()
                runBlocking(TestMain.dispatcher) { app.close() }
            }
        }
    }
}
