package com.edde746.plezy.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.edde746.plezy.image.Artwork
import com.edde746.plezy.presentation.browse.CardAttribution
import com.edde746.plezy.presentation.browse.HubUi
import com.edde746.plezy.presentation.home.HomeStore
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.ui.TvFrame
import com.edde746.plezy.ui.components.HubRow
import com.edde746.plezy.ui.movieCard
import com.edde746.plezy.ui.theme.LocalAppearance
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fork: Friends' activity cards render attribution with avatar, work via D-pad on TV, and feed FocusInfo. */
@OptIn(ExperimentalTestApi::class)
class FriendsActivityCardTest {
    private val first = movieCard("f1", "Dune: Part Two").copy(
        caption = "Alice · watched",
        attribution = CardAttribution(
            name = "Alice",
            action = "watched",
            avatar = Artwork.fixed("https://plex.tv/users/alice/avatar"),
        ),
    )

    private val second = movieCard("f2", "Severance").copy(
        caption = "Bob · rated 4.5★",
        attribution = CardAttribution(
            name = "Bob",
            action = "rated 4.5★",
            avatar = null,
        ),
    )

    @Test
    fun friendsActivityCardsShowAttributionAndNavigateByDpad() = runComposeUiTest {
        val opened = mutableListOf<String>()
        val hub = HubUi(
            id = HomeStore.FRIENDS_ACTIVITY_ID,
            title = "Friends' activity",
            items = listOf(first, second),
            shape = CardShape.POSTER,
            more = false,
        )
        setContent {
            TvFrame {
                Column {
                    FocusInfo({ second }, Modifier.height(180.dp))
                    HubRow(
                        hub = hub,
                        appearance = LocalAppearance.current,
                        onCardClick = { opened += it.id },
                    )
                }
            }
        }

        val firstCard = onNodeWithContentDescription("Dune: Part Two")
        val secondCard = onNodeWithContentDescription("Severance")
        firstCard.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Alice · watched"))
        secondCard.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Bob · rated 4.5★"))
        onAllNodesWithTag("card.attribution").assertCountEquals(2)
        onNodeWithText("Bob · rated 4.5★").assertIsDisplayed()

        // D-pad focus moves across the shelf and DirectionCenter activates the focused card.
        firstCard.requestFocus()
        waitForIdle()
        firstCard.assertIsFocused()

        firstCard.performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        secondCard.assertIsFocused()

        secondCard.performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        assertEquals(listOf("f2"), opened)
    }
}
