package com.edde746.plezy.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.presentation.browse.toCardUi
import com.edde746.plezy.presentation.detail.DetailHeroUi
import com.edde746.plezy.presentation.theme.AppearanceSettings
import com.edde746.plezy.ui.TvFrame
import com.edde746.plezy.ui.detail.TitleArt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Fork: one preference controls both original-title subtitles, with no artwork/network required. */
@OptIn(ExperimentalTestApi::class)
class OriginalTitlePanelTest {
    private val card = MediaItem("1", BackendKind.PLEX, MediaKind.MOVIE, title = "English name", originalTitle = "原題").toCardUi(null)
    private val hero = DetailHeroUi(title = "English name", episodeTitle = null, logo = null, backdrops = emptyList(), poster = null,
        tagline = null, metadata = emptyList(), genres = emptyList(), summary = null, qualityLabels = emptyList(), sizeLabel = null,
        edition = null, ratings = emptyList(), ratingsLine = false, originalTitle = "原題")
    @Test fun captionAndBadgesShareALineAndCompactPanelOmitsDescription() = runComposeUiTest {
        val episode = card.copy(caption = "S1 E12 · MacPherson", metadata = "TV Show · TV-14 · 2009", summary = "A description")
        setContent { TvFrame(settings = AppearanceSettings(homeFocusInfoSize = 50)) {
            FocusInfo({ episode }, Modifier.height(180.dp))
        } }
        val caption = onNodeWithText("S1 E12 · MacPherson").fetchSemanticsNode().boundsInRoot
        val badge = onNodeWithText("TV Show").fetchSemanticsNode().boundsInRoot
        assertTrue(badge.left >= caption.right && badge.top < caption.bottom && badge.bottom > caption.top)
        onNodeWithText("A description").assertDoesNotExist()
    }
    @Test fun subtitlesAppearInBothPanelsByDefault() = runComposeUiTest {
        setContent { TvFrame { Column {
            FocusInfo({ card }, Modifier.height(220.dp))
            TitleArt(hero, centred = false, DpSize(180.dp, 60.dp))
        } } }
        onAllNodesWithText("原題").assertCountEquals(2)
    }
    @Test fun preferenceHidesBothSubtitles() = runComposeUiTest {
        setContent { TvFrame(settings = AppearanceSettings(showOriginalTitles = false)) { Column {
            FocusInfo({ card }, Modifier.height(220.dp))
            TitleArt(hero, centred = false, DpSize(180.dp, 60.dp))
        } } }
        onAllNodesWithText("原題").assertCountEquals(0)
    }
}
