package com.edde746.plezy.ui.home

import com.edde746.plezy.ui.theme.LocalAppearance
import com.edde746.plezy.ui.theme.asDescription
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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

/** The panel's height on TV: about a third of a 1080p screen (960 × 540 dp), as 2.x's hero gave the focused item. */
internal val FocusInfoHeight: Dp = 190.dp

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
    // A larger description text size grows the panel by its three lines' extra height (bodyLarge's 24 sp line each).
    val descriptions = LocalAppearance.current.textScales.descriptions
    Box(
        modifier
            .fillMaxWidth()
            .height(FocusInfoHeight + (72 * (descriptions - 1f)).coerceAtLeast(0f).dp)
            .padding(start = dimens.screenPadding, end = dimens.screenPadding, top = 20.dp, bottom = 4.dp)
            .testTag("home.focusInfo"),
        contentAlignment = Alignment.BottomStart,
    ) {
        AnimatedContent(
            targetState = shown,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            contentKey = { it?.id },
            label = "focusInfo",
        ) { item ->
            if (item != null) FocusInfoContent(item)
        }
    }
}

@Composable
private fun FocusInfoContent(item: MediaCardUi) {
    Column(
        Modifier.widthIn(max = 720.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val title = @Composable {
            Text(
                item.title,
                style = MaterialTheme.typography.headlineMedium,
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
                modifier = Modifier.widthIn(max = 320.dp).height(56.dp),
                contentScale = ContentScale.Fit,
                alignment = Alignment.BottomStart,
                error = { title() },
                logo = LogoRecolour.TITLE,
            )
        }
        // The caption names the episode ("S1 E4 · Title") on Continue Watching; for a movie it is only the year, which
        // the metadata line already has.
        val caption = item.caption?.takeIf { item.metadata == null || !item.metadata!!.contains(it) }
        if (caption != null) {
            Text(
                caption,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        item.metadata?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = PlezyColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        item.summary?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge.asDescription(), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
