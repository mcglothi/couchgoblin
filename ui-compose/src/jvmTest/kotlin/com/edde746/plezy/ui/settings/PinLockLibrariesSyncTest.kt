package com.edde746.plezy.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.model.MediaLibrary
import com.edde746.plezy.presentation.libraries.LibrariesLoad
import com.edde746.plezy.presentation.libraries.LibrariesUiState
import com.edde746.plezy.servers.LibraryLockConfig
import com.edde746.plezy.servers.LibraryLockEligibility
import com.edde746.plezy.servers.LibraryLockState
import com.edde746.plezy.ui.adaptive.AdaptiveLayout
import com.edde746.plezy.ui.components.OverlayHostBox
import com.edde746.plezy.ui.theme.PlezyTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Fork: a library's "needs the PIN" checkbox shows on the PIN Lock page and in Manage libraries; both write the lock's
 * one stored set, so a change on either page shows on the other.
 */
@OptIn(ExperimentalTestApi::class)
class PinLockLibrariesSyncTest {
    private var lock by mutableStateOf(
        LibraryLockState(
            config = LibraryLockConfig(ownerProfileId = "p"),
            activeProfileId = "p",
            unlockedBy = "p",
            eligibility = LibraryLockEligibility.PROFILE_PIN,
            isInitialized = true,
        ),
    )
    private var onPinPage by mutableStateOf(false)
    private val libraries = LibrariesUiState(load = LibrariesLoad.CONTENT, libraries = listOf(MOVIES, SHOWS))

    @Test
    fun aLibraryCheckedOnOnePageIsCheckedOnTheOther() = runComposeUiTest {
        show()
        checkbox("Movies").assertIsOff().performClick()
        waitForIdle()
        assertEquals(setOf(MOVIES.globalKey), lock.config.lockedKeys)

        onPinPage = true
        waitForIdle()
        checkbox("Movies").assertIsOn()
        checkbox("Shows").assertIsOff().performClick()
        checkbox("Movies").performClick()
        waitForIdle()
        assertEquals(setOf(SHOWS.globalKey), lock.config.lockedKeys)

        onPinPage = false
        waitForIdle()
        checkbox("Movies").assertIsOff()
        checkbox("Shows").assertIsOn()
    }

    @Test
    fun whileLockedThePinLockPageShowsTheLibrariesButTakesNoChange() = runComposeUiTest {
        lock = lock.copy(config = lock.config.copy(lockedKeys = setOf(MOVIES.globalKey)), unlockedBy = null)
        onPinPage = true
        show()
        checkbox("Movies").assertIsOn().assertIsNotEnabled()
        checkbox("Shows").assertIsOff().assertIsNotEnabled()
    }

    private fun ComposeUiTest.show() = setContent {
        val ui = PinLockUi(
            state = lock,
            onLocked = { key, locked ->
                val keys = lock.config.lockedKeys
                lock = lock.copy(config = lock.config.copy(lockedKeys = if (locked) keys + key else keys - key))
            },
        )
        PlezyTheme {
            Box(Modifier.size(412.dp, 3000.dp)) {
                AdaptiveLayout(FormFactor.HANDHELD) {
                    OverlayHostBox {
                        if (onPinPage) {
                            PinLockPane(ui, libraries.libraries)
                        } else {
                            ManageLibrariesPane(libraries, { emptyList() }, { _, _ -> }, { _, _ -> }, { _, _ -> }, onRetry = {}, lock = ui)
                        }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.checkbox(title: String) =
        onNode(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))

    private companion object {
        val MOVIES = MediaLibrary(id = "1", backend = BackendKind.JELLYFIN, title = "Movies", kind = MediaKind.MOVIE, serverId = "s1", serverName = "Home")
        val SHOWS = MediaLibrary(id = "2", backend = BackendKind.JELLYFIN, title = "Shows", kind = MediaKind.SHOW, serverId = "s1", serverName = "Home")
    }
}
