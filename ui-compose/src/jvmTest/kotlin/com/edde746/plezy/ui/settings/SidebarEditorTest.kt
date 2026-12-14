package com.edde746.plezy.ui.settings

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import com.edde746.plezy.presentation.navigation.*
import com.edde746.plezy.ui.TvFrame
import com.edde746.plezy.ui.navigation.NavigationScaffold
import com.edde746.plezy.ui.navigation.SideLibrary
import com.edde746.plezy.ui.icons.PlezyIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class SidebarEditorTest {
    @Test fun remoteTogglesAndMovesAcrossKindsThenDrops() = runComposeUiTest {
        var items by mutableStateOf(listOf(
            SidebarLayoutItem(SidebarLayout.HOME, SidebarLayoutKind.DESTINATION, true),
            SidebarLayoutItem("library:movies", SidebarLayoutKind.LIBRARY, true),
            SidebarLayoutItem(SidebarLayout.EXPLORE, SidebarLayoutKind.DESTINATION, true),
        ))
        setContent { TvFrame {
            SidebarEditor(items.map { SidebarLayoutEntry(it, it.id) }, { items = it })
        } }
        onNodeWithText(SidebarLayout.HOME).requestFocus()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        runOnIdle { assertEquals(false, items.first().visible) }
        onAllNodesWithText("Move")[0].requestFocus()
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        runOnIdle { assertEquals(listOf("library:movies", SidebarLayout.HOME, SidebarLayout.EXPLORE), items.map { it.id }) }
        // After dropping, Down navigates rather than moving the entry again.
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        runOnIdle { assertEquals(SidebarLayout.HOME, items[1].id) }
    }

    @Test fun sidebarUsesUnifiedOrderAndMenuOpensEditor() = runComposeUiTest {
        var opens = 0
        setContent { TvFrame {
            NavigationScaffold(
                destinations = listOf(TopLevelDestination.HOME, TopLevelDestination.SEARCH, TopLevelDestination.SETTINGS),
                selected = TopLevelDestination.HOME, onSelect = {}, showNavigation = true,
                sideLibraries = listOf(SideLibrary("movies", "Movies", null, PlezyIcons.VideoLibrary, onClick = {})),
                sidebarOrder = listOf(SidebarLayout.HOME, "library:movies", SidebarLayout.SEARCH, SidebarLayout.SETTINGS),
                onEditSidebar = { opens++ },
            ) { androidx.compose.material3.Text("Content") }
        } }
        onNodeWithContentDescription("Home").requestFocus()
        waitForIdle()
        val movie = onNodeWithText("Movies").fetchSemanticsNode().boundsInRoot
        val search = onNodeWithText("Search").fetchSemanticsNode().boundsInRoot
        kotlin.test.assertTrue(movie.top < search.top)
        onRoot().performKeyInput { pressKey(Key.Menu) }
        runOnIdle { assertEquals(1, opens) }
    }

    @Test fun infoViewportStartsBelowFocusedBackButton() = runComposeUiTest {
        setContent { TvFrame {
            SettingsInfoPane({}) { androidx.compose.material3.Text("Description\n".repeat(80)) }
        } }
        onNodeWithTag("settings.info.back").assertIsFocused()
        val back = onNodeWithTag("settings.info.back").fetchSemanticsNode().boundsInRoot
        val viewport = onNodeWithTag("settings.info.viewport").fetchSemanticsNode().boundsInRoot
        kotlin.test.assertTrue(viewport.top > back.bottom)
    }

    @Test fun previewHighlightsOnlyTheAffectedRegion() = runComposeUiTest {
        var id by mutableStateOf("home_focus_info_size")
        setContent { TvFrame { SettingPreview(id, null, 100f) } }
        onNodeWithTag("preview.highlight.details").assertExists()
        runOnIdle { id = "home_focus_info_title_size" }
        onNodeWithTag("preview.highlight.title").assertExists()
        onNodeWithTag("preview.highlight.details").assertDoesNotExist()
        runOnIdle { id = "text_scale_descriptions" }
        onNodeWithTag("preview.highlight.description").assertExists()
        runOnIdle { id = "sidebar_position" }
        onNodeWithTag("preview.highlight.sidebar").assertExists()
        runOnIdle { id = "size/home.landscape" }
        onAllNodesWithTag("preview.highlight.cards").assertCountEquals(6)
        runOnIdle { id = "size/home.poster" }
        onAllNodesWithTag("preview.highlight.cards")[0].assertIsDisplayed()
        runOnIdle { id = "text_scale_sidebar" }
        onNodeWithTag("preview.highlight.sidebar").assertExists()
        assertNull(SettingPreviews.highlight("unknown"))
    }
}
