package com.edde746.plezy.ui.home

import com.edde746.plezy.ui.theme.contentDirection
import com.edde746.plezy.ui.theme.scaledBy
import com.edde746.plezy.ui.probe.layoutProbe
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.offset
import com.edde746.plezy.ui.components.PlezySurface
import com.edde746.plezy.ui.components.FullTextOverlay
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import com.edde746.plezy.ui.theme.LocalAppearance
import com.edde746.plezy.ui.theme.asDescription
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.edde746.plezy.presentation.browse.MediaCardUi
import com.edde746.plezy.ui.image.LogoRecolour
import com.edde746.plezy.ui.image.RemoteImage
import com.edde746.plezy.ui.theme.LocalPlezyDimens
import com.edde746.plezy.ui.theme.PlezyColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** How long focus rests on a card before the panel follows it: a held D-pad doesn't redraw it for every card passed. */
private const val FOCUS_INFO_SETTLE_MS = 120L


/**
 * Fork: the focused item's details above Home's rows ([com.edde746.plezy.settings.AppSettings.homeFocusInfo]): its clear
 * logo (else its title), the caption ("S1 E4 · Title"), the metadata line and the description, so browsing Continue
 * Watching and the hubs shows what an item is without opening it, as 2.x's Home did. It takes no focus. [card] is read
 * only here, so focus moving between cards recomposes the panel, not Home. Harness name `home.focusInfo`.
 */
@Composable
internal fun FocusInfo(card: () -> MediaCardUi?, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf<MediaCardUi?>(null) }
    LaunchedEffect(Unit) {
        snapshotFlow(card).collectLatest {
            if (shown != null) delay(FOCUS_INFO_SETTLE_MS)
            shown = it
        }
    }
    val dimens = LocalPlezyDimens.current
    // Fork: the description opened in full (Up from the rows to it, then Select).
    var reading by remember { mutableStateOf<MediaCardUi?>(null) }
    reading?.let { item -> FullTextOverlay(item.title, item.summary.orEmpty()) { reading = null } }
    // Its height is [modifier]'s (the user's share of Home); the description takes what the rest leaves.
    Box(
        modifier
            .fillMaxWidth()
            .padding(start = dimens.screenPadding, end = dimens.screenPadding, top = 12.dp, bottom = 4.dp)
            .testTag("home.focusInfo"),
        // Fork: anchored at the top, so the title stays put from item to item; a short description leaves the room
        // under it to the artwork.
        contentAlignment = Alignment.TopStart,
    ) {
        AnimatedContent(
            targetState = shown,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            modifier = Modifier.fillMaxSize(),
            contentKey = { it?.id },
            label = "focusInfo",
        ) { item ->
            if (item != null) FocusInfoContent(item) { reading = item }
        }
    }
}

/** Fork: a logo's box at 100% title size; the Sizes slider scales both. */
internal val FOCUS_LOGO_HEIGHT = 72.dp
internal val FOCUS_LOGO_WIDTH = 400.dp

/** Fork: panel padding and gaps reserved by HomeScreen's minimum. */
internal val FOCUS_INFO_CHROME = 28.dp

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FocusInfoContent(item: MediaCardUi, onRead: () -> Unit) {
    Column(
        Modifier.widthIn(max = 760.dp).fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val titleSize = LocalAppearance.current.homeFocusInfoTitleSize * LocalAppearance.current.textScales.titles
        val title = @Composable {
            Text(
                item.title,
                // Fork: the show's (or film's) name large, as its logo would stand.
                style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold).scaledBy(titleSize),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val logo = item.logo
        if (logo == null) {
            title()
        } else {
            RemoteImage(
                logo,
                contentDescription = item.title,
                // A width of its own: a logo has none until it loads, and Fit would keep it at nothing.
                modifier = Modifier.widthIn(max = FOCUS_LOGO_WIDTH * titleSize).fillMaxWidth().height(FOCUS_LOGO_HEIGHT * titleSize),
                contentScale = ContentScale.Fit,
                alignment = Alignment.BottomStart,
                error = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart) { title() } },
                logo = LogoRecolour.TITLE,
            )
        }
        // Fork: keep the original-language title small and separate from the localized title/logo.
        if (LocalAppearance.current.showOriginalTitles) item.originalTitle?.let {
            Text(it, Modifier.layoutProbe("home.focusInfo.originalTitle"), style = MaterialTheme.typography.bodySmall.contentDirection(),
                color = PlezyColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // The caption names the episode ("S1 E4 · Title") on Continue Watching; for a movie it is only the year, which
        // the metadata line already has.
        val caption = item.caption?.takeIf { item.metadata == null || !item.metadata!!.contains(it) }
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            // Fork: show the friend's avatar beside their activity caption in the TV focus panel.
            item.attribution?.let { com.edde746.plezy.ui.components.FriendAvatar(it, size = 24.dp) }
            if (caption != null) Text(
                caption, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            item.metadata?.split(" · ", " • ")?.filter { it.isNotBlank() }?.forEach { label ->
                com.edde746.plezy.ui.components.Badge(label)
            }
        }
        item.summary?.takeIf { LocalAppearance.current.homeFocusInfoSize > 0.6f }?.let {
            // As many lines as the panel has room for, cut short with an ellipsis; it takes focus (Up from the rows),
            // and Select opens it in full.
            PlezySurface(
                onClick = onRead,
                modifier = Modifier.weight(1f, fill = false).offset(x = (-8).dp).layoutProbe("home.focusInfo.description"),
                shape = MaterialTheme.shapes.small,
                color = Color.Transparent,
                grows = false,
            ) {
                BoxWithConstraints {
                    val style = MaterialTheme.typography.bodyLarge.asDescription()
                    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
                    val lines = ((maxHeight - 16.dp) / lineHeight).toInt().coerceAtLeast(1)
                    Text(it, Modifier.padding(8.dp), style = style, maxLines = lines, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
