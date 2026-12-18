package com.edde746.plezy.ui.settings

import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onLast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.edde746.plezy.app.*
import com.edde746.plezy.data.DatabaseFactory
import com.edde746.plezy.data.settings.HomeLayout
import com.edde746.plezy.data.settings.HomeDesign
import com.edde746.plezy.data.settings.HomeRows
import com.edde746.plezy.data.settings.HomeStudio
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.presentation.settings.SettingsPageId
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.ThemeMode
import com.edde746.plezy.strings.T
import com.edde746.plezy.ui.navigation.NavigationScaffold
import com.edde746.plezy.ui.TestDesktop
import com.edde746.plezy.ui.home.HomeEditor
import com.edde746.plezy.ui.movieCard
import com.edde746.plezy.presentation.browse.HubUi
import com.edde746.plezy.presentation.browse.LoadState
import com.edde746.plezy.presentation.home.HomeUiState
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.ui.TestMain
import com.edde746.plezy.ui.app.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

/** Fork: A 1080p TV viewport exercises setup return focus and applies a first-row theme with Select. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class TaskSettingsTvTest {
    @BeforeTest
    fun prepare() {
        TestMain.install()
        SystemInputs.report(listOf("en"), region = null, captions = false, audioDescriptions = false)
    }

    private val dispatcher = NavigationEventDispatcher()
    private val back = DirectNavigationEventInput().also(dispatcher::addInput)

    @Test
    fun quickSettingsOpensPinnedControl(): Unit = television { app, _ ->
        val device = app.graph.data.deviceSettings
        runBlocking(TestMain.dispatcher) { device.set(AppSettings.quickPins, listOf("hide_spoilers")) }
        onNode(hasText(T.homeEditor.pins) and hasClickAction()).performClick()
        val item = hasText(T.settings.hideSpoilers) and hasClickAction()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(item).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(item).onLast().performClick()
        waitUntil(timeoutMillis = 10_000) {
            (app.navigator.backStack.value.lastOrNull() as? Route.SettingsPage)?.arg?.endsWith("#hide_spoilers") == true
        }
    }

    @Test
    fun viewsStagesAndSavesDetailPreference(): Unit = television { app, _ ->
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/appearance"))
        val views = hasText(T.homeEditor.views) and hasClickAction()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(views).fetchSemanticsNodes().isNotEmpty() }
        onNode(views).performClick()
        onNode(hasText(T.homeEditor.cast) and hasClickAction()).performClick()
        assertTrue(app.views.value.cast)
        System.getenv("SCREENSHOT_DIR")?.let {
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "views-tv.png"))
        }
        onNode(hasText(T.common.save) and hasClickAction()).performClick()
        waitUntil(timeoutMillis = 10_000) { !app.views.value.cast }
    }

    @Test
    fun saveAsTrimsNameAndWaitsForHomeSave(): Unit = television { app, _ ->
        val labels = T.homeEditor
        fun click(label: String) = onAllNodes(hasText(label) and hasClickAction()).onLast().performClick()
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/home"))
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(labels.title) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        click(labels.title)
        click(labels.designs)
        click(labels.saveAs)
        onNode(hasSetTextAction()).performTextInput("  After dark  ")
        click(T.common.save)
        onAllNodes(hasText("After dark")).onFirst().assertExists()
        assertTrue(app.homeStudio.value.designs.isEmpty())
        click(labels.done)
        click(T.common.save)
        waitUntil(timeoutMillis = 10_000) { app.homeStudio.value.designs.singleOrNull()?.name == "After dark" }
    }

    @Test
    fun rowEditorKeepsOriginalHubsAvailable(): Unit = television { app, _ ->
        val hubs = listOf("Recently added", "Because you watched", "Top rated", "Family movies", "Documentaries", "Concerts").mapIndexed { i, title ->
            HubUi("hub$i", title, listOf(movieCard("movie$i")), CardShape.POSTER)
        }
        val state = HomeUiState(LoadState.CONTENT, null, hubs, false, null)
        val layout = HomeRows(listOf("hub2", "hub1", "hub0"), listOf("hub1"))
        assertEquals(listOf("hub2", "hub0", "hub3", "hub4", "hub5"), state.arranged(layout).hubs.map { it.id })
        assertEquals(hubs, state.hubs)
        runOnIdle { sampleHome = state }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        onNode(hasText(T.homeEditor.rows) and hasClickAction()).assertIsFocused()
        select()
        waitForIdle()
        fun row() = onNode(hasText("Recently added", substring = true) and hasClickAction())
        row().assertIsFocused()
        select()
        repeat(5) { onRoot().performKeyInput { pressKey(Key.DirectionDown) } }
        waitForIdle()
        row().assertIsFocused().assertIsDisplayed()
        repeat(4) { onRoot().performKeyInput { pressKey(Key.DirectionUp) } }
        waitForIdle()
        row().assertIsFocused().assertIsDisplayed()
        select()
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        select()
        onNode(hasText(T.homeEditor.show) and hasClickAction()).assertExists()
        System.getenv("SCREENSHOT_DIR")?.let {
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "arrange-rows.png"))
        }
        onNode(hasText(T.homeEditor.done) and hasClickAction()).performClick()
        assertEquals(HomeRows(), app.homeStudio.value.rows)
        onNode(hasText(T.common.save) and hasClickAction()).performClick()
        waitUntil(timeoutMillis = 10_000) { sampleHome == null && app.homeStudio.value.rows.hidden == listOf("hub0") }
        assertEquals(listOf("hub1", "hub0", "hub2", "hub3", "hub4", "hub5"), app.homeStudio.value.rows.order)
    }

    @Test
    fun loadNamedDesignUsesSelectedRowAndStagesItsOrder(): Unit = television { app, _ ->
        val labels = T.homeEditor
        val movie = HomeLayout.cinema.copy(rows = HomeRows(listOf("movies", "series"), listOf("news")))
        val designs = listOf(HomeDesign("Movie night", movie), HomeDesign("Weekend", HomeLayout.compact))
        val device = app.graph.data.deviceSettings
        runBlocking(TestMain.dispatcher) { device.set(AppSettings.homeStudio, HomeStudio(designs = designs)) }
        waitUntil(timeoutMillis = 10_000) { app.homeStudio.value.designs.size == 2 }
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/home"))
        fun button(name: String) = onNode(hasText(name) and hasClickAction())
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(labels.title) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        button(labels.title).performClick()
        button(labels.designs).performClick()
        waitForIdle()
        button("Movie night").assertIsFocused()
        System.getenv("SCREENSHOT_DIR")?.let {
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "my-designs.png"))
        }
        select()
        button(labels.load).assertIsFocused()
        select()
        onNodeWithText("Movie night", substring = true).assertExists()
        assertEquals(HomeRows(), app.homeStudio.value.rows)
        button(T.common.save).performClick()
        waitUntil(timeoutMillis = 10_000) { app.homeStudio.value.rows == movie.rows }
        assertEquals(120, runBlocking(TestMain.dispatcher) { device.value(AppSettings.surfaceCardSizes)["home.poster"] })
        assertEquals(designs, app.homeStudio.value.designs)
    }

    @Test
    fun suggestedSearchOpensHomeResultsWithoutTyping(): Unit = television { app, _ ->
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/search"))
        val home = hasText(T.common.home) and hasClickAction()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(home).fetchSemanticsNodes().isNotEmpty() }
        onNode(home).requestFocus()
        waitForIdle()
        System.getenv("SCREENSHOT_DIR")?.let {
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "settings-search.png"))
        }
        select()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("home")).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        System.getenv("SCREENSHOT_DIR")?.let {
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "settings-results.png"))
        }
        onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(T.settings.homeFocusInfo, substring = true))
        onNode(hasText(T.homeEditor.title) and hasClickAction()).performClick()
        onNode(hasText(T.homeEditor.preset) and hasClickAction()).assertIsFocused()
    }

    @Test
    fun homeEditorDiscardsWithoutWriting(): Unit = television { app, _ ->
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/home"))
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(T.homeEditor.title) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        onNode(hasText(T.homeEditor.title) and hasClickAction()).performClick()
        onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        onNodeWithText(T.homeEditor.compact, substring = true).assertExists()
        runOnIdle { back.backCompleted() }
        onNode(hasText(T.common.cancel) and hasClickAction()).assertIsFocused()
        onNode(hasText(T.themeEditor.discard) and hasClickAction()).performClick()
        waitForIdle()
        onNodeWithText(T.homeEditor.preset).assertDoesNotExist()
        runBlocking(TestMain.dispatcher) {
            val settings = app.graph.data.deviceSettings
            assertEquals(true, settings.value(AppSettings.homeFocusInfo))
            assertEquals(false, settings.value(AppSettings.homeShortcuts))
            assertTrue(settings.value(AppSettings.surfaceCardSizes).isEmpty())
        }
    }

    @Test
    fun deviceNameKeyboardOwnsRemoteFocus(): Unit = television { app, _ ->
        // Supply pairing state without opening a network listener in the test.
        @Suppress("UNCHECKED_CAST")
        val remote = AppSession::class.java.getDeclaredField("remoteControlInfo").apply { isAccessible = true }
            .get(app) as kotlinx.coroutines.flow.MutableStateFlow<com.edde746.plezy.presentation.settings.RemoteControlInfo?>
        runBlocking(TestMain.dispatcher) {
            app.graph.data.deviceSettings.set(AppSettings.tvKeyboard, com.edde746.plezy.settings.TvKeyboardMode.IN_APP)
            app.graph.data.deviceSettings.set(AppSettings.remoteControlName, "Tube")
        }
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/remote#remote_control_name"))
        val name = hasText(T.settings.remoteControlName) and hasClickAction()
        remote.value = com.edde746.plezy.presentation.settings.RemoteControlInfo(1234, "test", "127.0.0.1")
        waitUntil(timeoutMillis = 10_000) { onAllNodes(name).fetchSemanticsNodes().isNotEmpty() }
        onNode(name).requestFocus()
        fun press(key: Key) {
            onRoot().performKeyInput { pressKey(key) }
            waitForIdle()
        }
        press(Key.DirectionCenter)
        press(Key.DirectionCenter)
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        onNodeWithText("Tube12").assertExists()
        press(Key.Back)
        onNode(hasSetTextAction() and hasText("Tube12")).assertIsFocused()
    }

    @Test
    fun appearanceOpensHomeEditor(): Unit = television { app, _ ->
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/appearance"))
        val edit = hasText(T.homeEditor.title) and hasClickAction()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(T.settings.theme)).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onLast().performScrollToNode(edit)
        onNode(edit).requestFocus()
        select()
        onNode(hasText(T.homeEditor.preset) and hasClickAction()).assertIsFocused()
    }

    @Test
    fun homeEditorStagesThenSavesFromRemote(): Unit = television { app, _ ->
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/home"))
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(T.homeEditor.title) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        val edit = onNode(hasText(T.homeEditor.title) and hasClickAction())
        edit.requestFocus()
        select()
        onNode(hasText(T.homeEditor.preset) and hasClickAction()).assertIsFocused()
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        onNodeWithText(T.homeEditor.cinema, substring = true).assertExists()
        fun sizes() = runBlocking(TestMain.dispatcher) { app.graph.data.deviceSettings.value(AppSettings.surfaceCardSizes) }
        assertTrue(sizes().isEmpty())
        System.getenv("SCREENSHOT_DIR")?.let {
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "home-editor.png"))
        }
        repeat(6) { onRoot().performKeyInput { pressKey(Key.DirectionDown) } }
        onNode(hasText(T.common.save) and hasClickAction()).assertIsFocused()
        select()
        waitUntil(timeoutMillis = 10_000) { sizes()["home.poster"] == 120 }
        assertEquals(115, sizes()["home.landscape"])
    }

    @Test
    fun sliderArrowsNavigateAndSelectOpensAdjustment(): Unit = television { app, _ ->
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/appearance#home_focus_info_size"))
        waitUntil(timeoutMillis = 20_000) { onAllNodes(hasText(T.settings.homeFocusInfoSize, substring = true)).fetchSemanticsNodes().isNotEmpty() ||
            onAllNodes(hasText(T.settings.theme)).fetchSemanticsNodes().isNotEmpty() }
        // Fork: the row sits in Sizes, below the first screenful.
        onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onLast().performScrollToNode(hasText(T.settings.homeFocusInfoSize, substring = true))
        val row = onNode(hasText(T.settings.homeFocusInfoSize) and hasClickAction())
        row.requestFocus()
        val before = runBlocking(TestMain.dispatcher) { app.graph.data.deviceSettings.value(AppSettings.homeFocusInfoSize) }
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        // Fork: Right reaches More info, which opens the second column only on demand.
        onNodeWithContentDescription(T.settingsSections.moreInfoFor(T.settings.homeFocusInfoSize)).assertIsFocused()
        assertEquals(before, runBlocking(TestMain.dispatcher) { app.graph.data.deviceSettings.value(AppSettings.homeFocusInfoSize) })
        row.requestFocus()
        select()
        onNode(hasText(T.common.close) and hasClickAction()).assertExists()
        // Fork: Left traverses the editor instead of dismissing and losing the pending value.
        onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        onNode(hasText(T.common.close) and hasClickAction()).assertExists()
        onNode(hasText(T.common.close) and hasClickAction()).performClick()
        row.assertIsFocused()
    }

    @Test
    fun dependencySetupReturnsToTheFocusedRow(): Unit = television { app, _ ->
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/requests#search_seerr"))
        waitUntil(timeoutMillis = 20_000) { onAllNodes(hasText(T.settings.searchSeerr, substring = true) and isFocusable()).fetchSemanticsNodes().isNotEmpty() }
        val row = onNode(hasText(T.settings.searchSeerr, substring = true) and isFocusable())
        row.requestFocus()
        waitForIdle()
        onNode(hasText(T.settingsSections.setup("Seerr")) and hasClickAction()).assertDoesNotExist()
        onNodeWithContentDescription(T.settingsSections.moreInfoFor(T.settings.searchSeerr)).performClick()
        onNode(hasText(T.settingsSections.setup("Seerr")) and hasClickAction()).assertExists()
        onNode(hasText(T.settingsSections.scopeDevice)).assertExists()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", Files.createTempFile("couchgoblin-settings-tv-", ".png").toFile())
        onNode(hasText(T.settingsSections.setup("Seerr")) and hasClickAction()).performClick()
        waitUntil { app.navigator.backStack.value.last() == Route.SeerrConnect }
        runBlocking(TestMain.dispatcher) { app.navigator.back() }
        waitForIdle()
        row.assertIsFocused()
    }

    @Test
    fun openingTheGalleryPreservesBuiltInThemeAndSelectAppliesAnEarlyCard(): Unit = television { app, preview ->
        runBlocking(TestMain.dispatcher) { app.graph.data.deviceSettings.set(AppSettings.themeMode, ThemeMode.OLED) }
        open(app, Route.SettingsPage(SettingsPageId.THEME))
        waitForIdle()
        assertNull(preview().scheme, "opening the gallery does not replace a built-in palette")
        val card = onAllNodes(hasText("Docket") and isFocusable()).onFirst()
        card.requestFocus()
        select()
        onNode(hasText(T.themeGallery.use) and isFocusable()).requestFocus()
        select()
        waitUntil { app.navigator.backStack.value.last() == Route.Settings }
        assertEquals("docket", runBlocking(TestMain.dispatcher) { app.graph.data.deviceSettings.value(AppSettings.base16Scheme) })
        assertEquals(ThemeMode.BASE16, runBlocking(TestMain.dispatcher) { app.graph.data.deviceSettings.value(AppSettings.themeMode) })
    }

    private fun ComposeUiTest.select() {
        onRoot().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyDown))
        onRoot().performKeyPress(KeyEvent(Key.Enter, KeyEventType.KeyUp))
        waitForIdle()
    }

    /** Fork: with SCREENSHOT_DIR set, the TV settings screens as PNGs for review and the README. */
    @Test
    fun screenshots(): Unit = System.getenv("SCREENSHOT_DIR").let { dir -> if (dir == null) return else television { app, _ ->
        fun shot(name: String) { waitForIdle(); Thread.sleep(400); waitForIdle(); javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", java.io.File(dir, "$name.png")) }
        open(app, Route.SettingsPage(SettingsPageId.GENERAL, "section/appearance"))
        shot("settings-appearance")
        onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction()).onLast().performScrollToNode(hasText(T.settings.homeFocusInfoSize, substring = true))
        shot("settings-sizes")
        runBlocking(TestMain.dispatcher) { app.navigator.navigate(Route.SettingsPage(SettingsPageId.SUBTITLE_STYLING)) }
        waitUntil(timeoutMillis = 20_000) { onAllNodes(hasText(T.subtitlingStyling.fontSize)).fetchSemanticsNodes().isNotEmpty() }
        shot("settings-subtitles")
        runBlocking(TestMain.dispatcher) { app.navigator.navigate(Route.SettingsPage(SettingsPageId.THEME)) }
        waitUntil(timeoutMillis = 20_000) { onAllNodes(hasText("Docket", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        shot("settings-themes")
    } }

    private fun ComposeUiTest.open(app: AppSession, route: Route) {
        runBlocking(TestMain.dispatcher) { app.navigator.navigate(route) }
        waitForIdle()
        waitUntil(timeoutMillis = 20_000) { onAllNodes(hasText(T.settingsSections.advanced)).fetchSemanticsNodes().isNotEmpty() }
    }

    private var sampleHome by mutableStateOf<HomeUiState?>(null)

    private fun television(test: ComposeUiTest.(AppSession, () -> ThemePreviewState) -> Unit): Unit = runComposeUiTest {
        AppBootstrap.local(DatabaseFactory.inMemory(), BuildFlavor.SIDELOADED, "test").use { boot ->
            val base = TestDesktop(Files.createTempDirectory("settings-tv").toString())
            val platform = object : PlezyPlatform by base {
                override val formFactor = FormFactor.TV
                override val device = DeviceIdentity("Android", "11", "TV", "test-tv", isTv = true)
            }
            val app = runBlocking(TestMain.dispatcher) { AppSession(boot.graph, platform, TopLevelDestination.SETTINGS) }
            lateinit var preview: ThemePreviewState
            val owner = object : NavigationEventDispatcherOwner {
                override val navigationEventDispatcher = dispatcher
            }
            setContent {
                CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                    val appearance by app.appearance.collectAsState()
                    PlezyFrame(boot.graph, platform, appearance, Modifier.size(960.dp, 540.dp)) {
                        preview = LocalThemePreview.current
                        sampleHome?.let { HomeEditor(app, it) { sampleHome = null } }
                        val stack by app.navigator.backStack.collectAsState()
                        val route = stack.last()
                        val holder = rememberSaveableStateHolder()
                        NavigationScaffold(TopLevelDestination.entries, TopLevelDestination.SETTINGS, {}, showNavigation = false) {
                            holder.SaveableStateProvider(route.toString()) {
                                if (route == Route.Settings || route is Route.SettingsPage) SettingsScreen(app, route) else Box(Modifier.size(960.dp, 540.dp))
                            }
                        }
                    }
                }
            }
            try {
                waitUntil(timeoutMillis = 20_000) { onAllNodes(hasText(T.settingsSections.advanced)).fetchSemanticsNodes().isNotEmpty() }
                test(app) { preview }
            } finally {
                runBlocking(TestMain.dispatcher) { app.close() }
            }
        }
    }
}
