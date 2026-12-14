package com.edde746.plezy.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.edde746.plezy.strings.T
import com.edde746.plezy.presentation.settings.SettingChoiceRow
import com.edde746.plezy.presentation.settings.SettingRow
import com.edde746.plezy.presentation.settings.SettingSliderRow
import com.edde746.plezy.ui.theme.PlezyColors
import com.edde746.plezy.ui.theme.scaledBy

/**
 * Fork: live miniatures for settings that change how things look. Each is a few static boxes and one line of text,
 * cheap enough to recompose on every slider step on a 2 GB TV; no images are decoded.
 *
 * [option] is the choice's id (an enum name, or `sizeN` for Home card size); [value] a slider's value.
 */
internal object SettingPreviews {
    private val sliders = setOf(
        "library_density", "home_focus_info_size", "home_focus_info_title_size",
        "text_scale_sidebar", "text_scale_descriptions", "text_scale_cards",
    )
    private val choices = setOf("view_mode", "grid_spacing", "episode_poster_mode", "sidebar_position", "home_card_size")
    val sidebarIds = setOf("sidebar_position", "sidebar_libraries", "sidebar_library_pins", "sidebar_shortcuts", "edit_sidebar", "group_libraries_by_server")

    fun has(id: String): Boolean = id in sidebarIds || id in SUBTITLE_PREVIEW_IDS || id in sliders || id in choices || id.startsWith("size/") || id.startsWith("text_scale_")

    // Fork: a semantic target, rather than an arbitrary focused card, identifies what changes.
    fun highlight(id: String): String? = when {
        id == "home_focus_info_size" -> "details"
        id == "home_focus_info_title_size" || id == "text_scale_titles" -> "title"
        id == "text_scale_descriptions" -> "description"
        id == "text_scale_headers" -> "headers"
        id == "text_scale_metadata" -> "metadata"
        id == "text_scale_cards" -> "cardText"
        id in sidebarIds || id == "text_scale_sidebar" -> "sidebar"
        id.startsWith("size/") || id == "home_card_size" -> "cards"
        else -> null
    }

    /** The value [row] holds now, as [Preview] takes it. */
    fun current(row: SettingRow): Pair<String?, Float?> = when (row) {
        is SettingSliderRow -> null to row.value.toFloat()
        is SettingChoiceRow -> row.options.firstOrNull { it.selected }?.id to null
        is com.edde746.plezy.presentation.settings.SettingColorRow -> row.hex to null
        else -> null to null
    }
}

private val Card = RoundedCornerShape(4.dp)

/** An inset accent outline reserves no space, so changing the target cannot resize the mock-up. */
@Composable
private fun Modifier.highlight(active: Boolean, target: String): Modifier =
    if (active) this.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)).testTag("preview.highlight.$target") else this

/** A card silhouette; the focused one carries the accent ring the app uses. */
@Composable
private fun MiniCard(width: Dp, height: Dp, focused: Boolean = false, highlight: Boolean = false) {
    Box(
        Modifier.size(width, height).highlight(highlight, "cards").background(PlezyColors.SurfaceHighest, Card)
            .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, Card) else Modifier),
    )
}

/** A screen-shaped frame (16:9) that the miniature is drawn in. */
@Composable
private fun Screen(content: @Composable () -> Unit) {
    Box(
        Modifier.width(240.dp).height(135.dp).background(PlezyColors.Surface, RoundedCornerShape(8.dp))
            .border(1.dp, PlezyColors.Hairline, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)).padding(8.dp),
    ) { content() }
}

@Composable
private fun Bar(width: Dp, height: Dp = 6.dp, color: Color = PlezyColors.MutedContent.copy(alpha = 0.5f)) {
    Box(Modifier.size(width, height).background(color, RoundedCornerShape(3.dp)))
}

/** Fork: the miniature for setting [id] at [option] or [value]; nothing for settings without one. */
@Composable
internal fun SettingPreview(id: String, option: String?, value: Float?, modifier: Modifier = Modifier) {
    if (!SettingPreviews.has(id)) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(T.sizes.previewLabel, style = MaterialTheme.typography.labelMedium, color = PlezyColors.MutedContent)
        when {
            id in SUBTITLE_PREVIEW_IDS -> SubtitlePreview(id, option, value)
            id in MOCK_HOME || id.startsWith("size/home.") -> MockHome(id, value)
            id == "size/library.density" -> Screen {
                val columns = (5 * (value ?: 100f) / 100f).roundToInt().coerceIn(2, 12)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(3) { r -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val width = (224.dp - 4.dp * (columns - 1)) / columns
                        repeat(columns) { c -> MiniCard(width, width * 1.45f, r == 0 && c == 0) }
                    } }
                }
            }
            id == "size/grid.gap" -> Screen {
                val gap = ((value ?: 12f) / 3f).dp
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(3) { r -> Row(horizontalArrangement = Arrangement.spacedBy(gap)) { repeat(6) { c -> MiniCard(30.dp, 42.dp, r == 0 && c == 0) } } }
                }
            }
            id.startsWith("size/") -> {
                val factor = (value ?: 100f) / 100f
                val landscape = id.endsWith(".landscape")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                    repeat(3) { i ->
                        MiniCard((if (landscape) 96.dp else 48.dp) * factor, (if (landscape) 54.dp else 72.dp) * factor, focused = i == 0, highlight = true)
                    }
                }
            }
            id == "text_scale_descriptions" -> Text(
                T.sizes.previewDescription, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(260.dp),
                style = MaterialTheme.typography.bodyMedium.scaledBy((value ?: 100f) / 100f),
            )
            id == "text_scale_headers" -> Text(T.sizes.previewHeader, style = MaterialTheme.typography.titleMedium.scaledBy((value ?: 100f) / 100f))
            id == "text_scale_sidebar" -> Column(Modifier.highlight(true, "sidebar").padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(T.common.search, T.settings.homeScreen).forEach {
                    Text(it, style = MaterialTheme.typography.titleSmall.scaledBy((value ?: 100f) / 100f))
                }
            }
            id.startsWith("text_scale_") -> Text(T.sizes.previewTitle, style = MaterialTheme.typography.bodyLarge.scaledBy((value ?: 100f) / 100f))
            id == "home_focus_info_title_size" -> Screen {
                Text(T.sizes.previewTitle, style = MaterialTheme.typography.titleLarge.scaledBy((value ?: 100f) / 100f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            id == "home_focus_info_size" -> Screen {
                val share = ((value ?: 45f) / 100f).coerceIn(0.2f, 0.7f)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(Modifier.fillMaxWidth().height(119.dp * share), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Bar(90.dp, 10.dp, PlezyColors.PrimaryText.copy(alpha = 0.8f))
                        Bar(150.dp); Bar(130.dp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { repeat(5) { MiniCard(40.dp, 24.dp, it == 0) } }
                }
            }
            id == "library_density" -> Screen {
                val columns = 9 - (value ?: 3f).toInt().coerceIn(1, 5)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(2) { r -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val width = (224.dp - 4.dp * (columns - 1)) / columns
                        repeat(columns) { c -> MiniCard(width, width * 1.45f, r == 0 && c == 0) }
                    } }
                }
            }
            id == "grid_spacing" -> Screen {
                val gap = when (option) { "TIGHT" -> 2.dp; "SPACIOUS" -> 12.dp; else -> 6.dp }
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(2) { r -> Row(horizontalArrangement = Arrangement.spacedBy(gap)) { repeat(5) { c -> MiniCard(36.dp, 50.dp, r == 0 && c == 0) } } }
                }
            }
            id == "view_mode" -> Screen {
                if (option == "LIST") Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(4) { i -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiniCard(18.dp, 24.dp, i == 0); Bar(120.dp); Bar(40.dp)
                    } }
                } else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { repeat(5) { MiniCard(38.dp, 56.dp, it == 0) } }
            }
            id == "episode_poster_mode" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                repeat(3) {
                    if (option == "EPISODE_THUMBNAIL") MiniCard(96.dp, 54.dp, it == 0) else MiniCard(48.dp, 72.dp, it == 0)
                }
            }
            id == "home_card_size" -> Screen {
                val index = option?.removePrefix("size")?.toIntOrNull() ?: 3
                val factor = listOf(0.85f, 0.6f, 0.75f, 0.9f, 1.1f, 1.3f).getOrElse(index) { 1f }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Bar(70.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(6) { MiniCard(40.dp * factor, 58.dp * factor, it == 0) } }
                }
            }
            id in SettingPreviews.sidebarIds -> Screen {
                Row(Modifier.fillMaxHeight()) {
                    Column(
                        Modifier.width(28.dp).fillMaxHeight().highlight(true, "sidebar").background(PlezyColors.SurfaceHigh, RoundedCornerShape(4.dp)).padding(5.dp),
                        verticalArrangement = if (option == "TOP") Arrangement.spacedBy(5.dp, Alignment.Top) else Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                    ) { repeat(4) { Box(Modifier.size(18.dp, 8.dp).background(if (it == 1) MaterialTheme.colorScheme.primary else PlezyColors.MutedContent.copy(alpha = 0.5f), RoundedCornerShape(2.dp))) } }
                    Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Bar(90.dp, 10.dp); Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { repeat(5) { MiniCard(30.dp, 44.dp) } }
                    }
                }
            }
        }
    }
}

/** Fork: the settings whose preview is the whole Home screen, so one size's effect on the others shows. */
private val MOCK_HOME = setOf(
    "home_focus_info_size", "home_focus_info_title_size", "text_scale_descriptions", "text_scale_headers",
    "text_scale_titles", "text_scale_cards", "text_scale_metadata",
)

/**
 * Fork: Home at a third of a TV's size (960×540 dp drawn in 320×180), laid out as HomeScreen lays it out: the details
 * panel's share, never below its title, badges and one line of description, then the rows under it, clipped at the
 * bottom as the screen clips them. Every current size applies; [id] at [value] replaces its own.
 */
@Composable
private fun MockHome(id: String, value: Float?) {
    val target = SettingPreviews.highlight(id)
    val a = com.edde746.plezy.ui.theme.LocalAppearance.current
    val v = value?.div(100f)
    val scales = a.textScales
    val titleScale = (if (id == "home_focus_info_title_size" && v != null) v else a.homeFocusInfoTitleSize) *
        (if (id == "text_scale_titles" && v != null) v else scales.titles)
    val desc = if (id == "text_scale_descriptions" && v != null) v else scales.descriptions
    val headers = if (id == "text_scale_headers" && v != null) v else scales.headers
    val cardsText = if (id == "text_scale_cards" && v != null) v else scales.cards
    val meta = if (id == "text_scale_metadata" && v != null) v else scales.metadata
    val share = if (id == "home_focus_info_size" && v != null) v else a.homeFocusInfoSize
    fun card(key: String) = if (id == "size/$key" && v != null) v else (a.surfaceCardSizes[key] ?: 100) / 100f
    val landscape = card("home.landscape")
    val poster = card("home.poster")
    val k = 1f / 3f
    val type = MaterialTheme.typography
    val density = androidx.compose.ui.platform.LocalDensity.current
    fun lh(style: androidx.compose.ui.text.TextStyle): Dp = with(density) { style.lineHeight.toDp() }
    // In the real screen's dp, as HomeScreen computes them.
    val cardH = 146.dp * landscape
    val reserve = cardH + lh(type.titleMedium) * headers + lh(type.titleMedium) * (2f * cardsText) + 64.dp
    val minHero = maxOf(lh(type.displaySmall) * titleScale, com.edde746.plezy.ui.home.FOCUS_LOGO_HEIGHT * titleScale) + lh(type.titleLarge) + 28.dp * meta +
        lh(type.bodyLarge) * desc + 16.dp + com.edde746.plezy.ui.home.FOCUS_INFO_CHROME
    val smallest = minOf(minHero, 540.dp * 0.7f)
    val hero = smallest + ((540.dp - reserve).coerceAtLeast(smallest) - smallest) * (0.55f + (share - 1f) * 0.9f).coerceIn(0f, 1f)
    Box(
        Modifier.width(320.dp).height(180.dp).background(PlezyColors.Surface, RoundedCornerShape(8.dp))
            .border(1.dp, PlezyColors.Hairline, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)),
    ) {
        Column(Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp)) {
            Column(Modifier.fillMaxWidth().height(hero * k).highlight(target == "details", "details").clip(RoundedCornerShape(0.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(T.sizes.previewTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.highlight(target == "title", "title"),
                    style = type.displaySmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold).scaledBy(titleScale * k))
                Row(Modifier.highlight(target == "metadata", "metadata"), horizontalArrangement = Arrangement.spacedBy(3.dp)) { repeat(3) { Bar(18.dp * meta, 6.dp * meta) } }
                Text(T.sizes.previewDescription, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(200.dp).highlight(target == "description", "description"),
                    style = type.bodyLarge.scaledBy(desc * k))
            }
            // Fork: bring the affected row into view, like scrolling Home, so its outline is never below the frame.
            val cardRows = if (id == "size/home.poster") listOf(poster to false, landscape to true) else listOf(landscape to true, poster to false)
            cardRows.forEach { (factor, wide) ->
                Text(T.sizes.previewHeader, maxLines = 1, style = type.titleMedium.scaledBy(headers * k), modifier = Modifier.padding(top = 3.dp).highlight(target == "headers", "headers"))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(top = 2.dp)) {
                    repeat(6) { i ->
                        Column(Modifier.highlight(target == "cardText", "cardText")) {
                            MiniCard((if (wide) 260.dp else 150.dp) * factor * k, (if (wide) 146.dp else 225.dp) * factor * k, focused = false, highlight = target == "cards" && (if (id.endsWith(".landscape")) wide else !wide))
                            Bar((if (wide) 60.dp else 36.dp) * factor * k * cardsText, 3.dp * cardsText)
                        }
                    }
                }
            }
        }
    }
}
