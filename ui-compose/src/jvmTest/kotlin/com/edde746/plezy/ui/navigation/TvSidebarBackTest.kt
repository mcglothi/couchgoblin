package com.edde746.plezy.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.browse.HubUi
import com.edde746.plezy.presentation.browse.LoadState
import com.edde746.plezy.presentation.home.HomeUiState
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.presentation.navigation.PlezyNavigator
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.ShellAvailability
import com.edde746.plezy.presentation.navigation.ShellBack
import com.edde746.plezy.presentation.navigation.ShellStore
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.theme.Appearance
import com.edde746.plezy.presentation.theme.AppearanceSettings
import com.edde746.plezy.ui.adaptive.AdaptiveLayout
import com.edde746.plezy.ui.app.ExitPrompt
import com.edde746.plezy.ui.app.LaunchFocusTest.TestPlatform
import com.edde746.plezy.ui.app.LocalPlezyPlatform
import com.edde746.plezy.ui.card
import com.edde746.plezy.ui.components.OverlayHostBox
import com.edde746.plezy.ui.components.PlezyButton
import com.edde746.plezy.ui.components.SystemBackHandler
import com.edde746.plezy.ui.components.backOnKeyUp
import com.edde746.plezy.ui.focus.LocalScreenFocus
import com.edde746.plezy.ui.focus.ScreenFocus
import com.edde746.plezy.ui.focus.arrowKeyFocus
import com.edde746.plezy.ui.focus.focusGate
import com.edde746.plezy.ui.home.HomeActions
import com.edde746.plezy.ui.home.HomeContent
import com.edde746.plezy.ui.icons.PlezyIcons
import com.edde746.plezy.ui.movieCard
import com.edde746.plezy.ui.probe.LayoutProbe
import com.edde746.plezy.ui.probe.LocalLayoutProbe
import com.edde746.plezy.ui.probe.layoutProbe
import com.edde746.plezy.ui.theme.LocalAppearance
import com.edde746.plezy.ui.theme.PlezyTheme
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * TV sidebar Back / Right / Select and exit prompt flows over [NavigationScaffold], [ShellStore], [HomeContent] and
 * [ExitPrompt].
 */
@OptIn(ExperimentalTestApi::class)
class TvSidebarBackTest {
    private class RecordingProbe : LayoutProbe {
        var focused: String? = null
        val placed = ConcurrentHashMap<String, Rect>()

        override fun place(name: String, bounds: Rect?) {
            if (bounds == null) placed.remove(name) else placed[name] = bounds
        }

        override fun focus(name: String, focused: Boolean) {
            if (focused) this.focused = name else if (this.focused == name) this.focused = null
        }
    }

    @AfterTest
    fun resetImages() {
        SingletonImageLoader.reset()
    }

    @Test
    fun backFromScrolledHomeRowOpensSidebarAndRightReturnsToLastFocusedShow() = runComposeUiTest {
        val probe = RecordingProbe()
        lateinit var shell: ShellStore
        homeShell(probe, onShell = { shell = it })

        onNode(card("Show 1")).assertIsFocused()
        assertSidebarCollapsed(probe, "nav.home")

        // Walk far enough along the row that Show 1 scrolls off and detaches from the LazyRow.
        repeat(8) { press(Key.DirectionRight) }
        onNode(card("Show 9")).assertIsFocused()

        press(Key.Back)
        assertEquals("nav.home", probe.focused)
        assertSidebarExpanded(probe, "nav.home")

        press(Key.DirectionRight)
        onNode(card("Show 9")).assertIsFocused()
        assertSidebarCollapsed(probe, "nav.home")
        assertFalse(shell.state.value.exitPrompt)
    }

    @Test
    fun reselectingHomeInSidebarCollapsesSidebarReturnsFocusAndDisarmsExitPrompt() = runComposeUiTest {
        val probe = RecordingProbe()
        lateinit var shell: ShellStore
        homeShell(probe, onShell = { shell = it })

        onNode(card("Show 1")).assertIsFocused()
        repeat(2) { press(Key.DirectionRight) }
        onNode(card("Show 3")).assertIsFocused()

        press(Key.Back)
        assertEquals("nav.home", probe.focused)
        assertSidebarExpanded(probe, "nav.home")

        press(Key.Back)
        assertTrue(shell.state.value.exitPrompt)
        assertTrue(probe.placed.containsKey("app.exitPrompt"), "exit prompt was not shown")

        press(Key.Enter)
        onNode(card("Show 3")).assertIsFocused()
        assertSidebarCollapsed(probe, "nav.home")
        assertFalse(shell.state.value.exitPrompt)
        assertFalse(probe.placed.containsKey("app.exitPrompt"), "exit prompt stayed visible after re-selecting Home")
    }

    @Test
    fun rightFromSidebarDisarmsExitPromptAndReturnsFocusToContent() = runComposeUiTest {
        val probe = RecordingProbe()
        lateinit var shell: ShellStore
        homeShell(probe, onShell = { shell = it })

        onNode(card("Show 1")).assertIsFocused()
        press(Key.DirectionRight)
        onNode(card("Show 2")).assertIsFocused()

        press(Key.Back)
        assertEquals("nav.home", probe.focused)
        press(Key.Back)
        assertTrue(shell.state.value.exitPrompt)
        assertTrue(probe.placed.containsKey("app.exitPrompt"))

        press(Key.DirectionRight)
        onNode(card("Show 2")).assertIsFocused()
        assertSidebarCollapsed(probe, "nav.home")
        assertFalse(shell.state.value.exitPrompt)
        assertFalse(probe.placed.containsKey("app.exitPrompt"), "exit prompt stayed visible after returning to content")
    }

    @Test
    fun exitPromptDisappearsAfterThreeSecondsOnSidebar() = runComposeUiTest {
        val probe = RecordingProbe()
        lateinit var shell: ShellStore
        homeShell(probe, onShell = { shell = it })

        onNode(card("Show 1")).assertIsFocused()
        press(Key.Back)
        assertEquals("nav.home", probe.focused)

        press(Key.Back)
        assertTrue(shell.state.value.exitPrompt)
        assertTrue(probe.placed.containsKey("app.exitPrompt"))

        mainClock.advanceTimeBy(3_001)
        waitForIdle()
        assertFalse(shell.state.value.exitPrompt)
        assertFalse(probe.placed.containsKey("app.exitPrompt"), "exit prompt did not clear after 3 seconds")
    }

    @Test
    fun reselectingCurrentSideLibraryCollapsesSidebarAndReturnsFocus() = runComposeUiTest {
        val probe = RecordingProbe()
        val navigator = PlezyNavigator(Route.Libraries)
        setContent {
            val scope = rememberCoroutineScope()
            val shell = remember {
                ShellStore(
                    navigator,
                    MutableStateFlow(ShellAvailability(offline = false, hasLiveTv = false, hasExplore = false)),
                    preferred = TopLevelDestination.LIBRARIES,
                    appleTv = false,
                    downloads = false,
                    parentScope = scope,
                )
            }
            val state by shell.state.collectAsState()
            val libraries = remember {
                listOf(
                    SideLibrary("movies", "Movies", null, PlezyIcons.Movie, current = true, onClick = { shell.selectLibrary("movies", standsFor = "movies") }),
                    SideLibrary("shows", "TV Shows", null, PlezyIcons.Tv, current = false, onClick = { shell.selectLibrary("shows", standsFor = "movies") }),
                )
            }
            tvShell(probe, shell, state.destinations, state.selected, sideLibraries = libraries) {
                Box(Modifier.fillMaxSize()) {
                    PlezyButton("Movie Card", onClick = {}, modifier = Modifier.padding(start = 48.dp, top = 120.dp).layoutProbe("screen.movie"))
                }
            }
        }
        onNodeWithText("Movie Card").requestFocus()
        waitForIdle()

        press(Key.Back)
        assertEquals("nav.library.movies", probe.focused)
        assertSidebarExpanded(probe, "nav.library.movies")

        press(Key.Enter)
        assertEquals("screen.movie", probe.focused)
        assertSidebarCollapsed(probe, "nav.library.movies")
    }

    private fun ComposeUiTest.homeShell(probe: RecordingProbe, onShell: (ShellStore) -> Unit) {
        val shows = (1..12).map { movieCard("show-$it", "Show $it") }
        val homeState = HomeUiState(
            load = LoadState.CONTENT,
            continueWatching = null,
            hubs = listOf(HubUi(id = "recent", title = "Recently Added", items = shows, shape = CardShape.POSTER)),
            hubsLoading = false,
            error = null,
        )
        val navigator = PlezyNavigator(Route.Home)
        setContent {
            val scope = rememberCoroutineScope()
            val shell = remember {
                ShellStore(
                    navigator,
                    MutableStateFlow(ShellAvailability(offline = false, hasLiveTv = false, hasExplore = false)),
                    preferred = TopLevelDestination.HOME,
                    appleTv = false,
                    downloads = false,
                    parentScope = scope,
                ).also(onShell)
            }
            val state by shell.state.collectAsState()
            tvShell(probe, shell, state.destinations, state.selected) {
                val screen = remember { ScreenFocus { true } }
                Box(Modifier.fillMaxSize().then(screen.modifier).focusGate { true }) {
                    CompositionLocalProvider(LocalScreenFocus provides screen) {
                        HomeContent(
                            homeState,
                            HomeActions(
                                open = { _, _ -> },
                                menu = { _, _ -> },
                                viewAll = {},
                                refresh = {},
                                retry = {},
                                messageShown = {},
                                openLibrary = {},
                            ),
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    @Composable
    private fun tvShell(
        probe: RecordingProbe,
        shell: ShellStore,
        destinations: List<TopLevelDestination>,
        selected: TopLevelDestination,
        sideLibraries: List<SideLibrary> = emptyList(),
        content: @Composable () -> Unit,
    ) {
        val state by shell.state.collectAsState()
        CompositionLocalProvider(
            LocalLayoutProbe provides probe,
            LocalPlezyPlatform provides TestPlatform(FormFactor.TV),
        ) {
            PlezyTheme {
                Box(Modifier.size(960.dp, 540.dp)) {
                    AdaptiveLayout(FormFactor.TV, Modifier.arrowKeyFocus()) {
                        CompositionLocalProvider(LocalAppearance provides Appearance.of(AppearanceSettings(homeShortcuts = false), FormFactor.TV, supporterUnlocked = false)) {
                            OverlayHostBox {
                                Box(Modifier.fillMaxSize().backOnKeyUp(escapeIsBack = { true }, onEscape = {})) {
                                    SystemBackHandler(enabled = true) {
                                        if (shell.back() == ShellBack.EXIT) Unit
                                    }
                                    NavigationScaffold(
                                        destinations = destinations,
                                        selected = selected,
                                        onSelect = shell::select,
                                        showNavigation = true,
                                        atRoot = true,
                                        sideLibraries = sideLibraries,
                                        onLeaveNavigation = shell::disarmExit,
                                    ) {
                                        content()
                                    }
                                    ExitPrompt(state.exitPrompt, Modifier.align(Alignment.BottomCenter))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun assertSidebarExpanded(probe: RecordingProbe, item: String) {
        val bounds = checkNotNull(probe.placed[item]) { "no bounds for $item" }
        assertTrue(bounds.width > 150f, "$item width=${bounds.width} expected expanded sidebar")
    }

    private fun assertSidebarCollapsed(probe: RecordingProbe, item: String) {
        val bounds = checkNotNull(probe.placed[item]) { "no bounds for $item" }
        assertTrue(bounds.width < 100f, "$item width=${bounds.width} expected collapsed sidebar")
    }

    private fun ComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }
}
