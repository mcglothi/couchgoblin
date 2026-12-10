package com.edde746.plezy.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edde746.plezy.data.settings.SubtitleAppearance
import com.edde746.plezy.strings.T

/** Fork: a font family drawn from [file] (Android) or found by [family] (desktop); null leaves the app's font. */
internal expect fun previewFontFamily(family: String, file: String?): FontFamily?

/** Fork: the subtitle style the Subtitle pages preview, and where a family's file is ([SubtitleFonts.previewFile]). */
internal class SubtitlePreviewContext(val appearance: SubtitleAppearance, val fontFile: (String) -> String?)
internal val LocalSubtitlePreview = compositionLocalOf<SubtitlePreviewContext?> { null }

internal val SUBTITLE_PREVIEW_IDS = setOf(
    "subtitle_font_size", "subtitle_text_color", "subtitle_position", "subtitle_border_size",
    "subtitle_border_color", "subtitle_background_opacity", "subtitle_background_color",
    "subtitle_bold", "subtitle_italic", "subtitle_font",
)

/**
 * Fork: a 16:9 frame with one subtitle line drawn as the player draws it: mpv's sizes are pixels of a 720-line picture,
 * scaled to the frame's height; [id]'s setting takes [value] (a slider's) or [option] (a colour's hex) in place of the
 * stored one, so a change shows before it is saved.
 */
@Composable
internal fun SubtitlePreview(id: String?, option: String?, value: Float?, modifier: Modifier = Modifier) {
    val context = LocalSubtitlePreview.current ?: return
    val stored = context.appearance
    val s = when (id) {
        "subtitle_font_size" -> value?.let { stored.copy(fontSize = it.toInt()) }
        "subtitle_border_size" -> value?.let { stored.copy(borderSize = it.toInt()) }
        "subtitle_background_opacity" -> value?.let { stored.copy(backgroundOpacity = it.toInt()) }
        "subtitle_position" -> value?.let { stored.copy(position = it.toInt()) }
        "subtitle_text_color" -> option?.let { stored.copy(textColor = it) }
        "subtitle_border_color" -> option?.let { stored.copy(borderColor = it) }
        "subtitle_background_color" -> option?.let { stored.copy(backgroundColor = it) }
        else -> null
    } ?: stored
    val family = remember(s.font) { s.font?.let { previewFontFamily(it, context.fontFile(it)) } }
    BoxWithConstraints(
        modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))
            .background(frameBrush()),
    ) {
        val px = maxHeight.value / 720f
        val style = TextStyle(
            fontSize = (s.fontSize * px).sp,
            fontWeight = if (s.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (s.italic) FontStyle.Italic else FontStyle.Normal,
            fontFamily = family ?: FontFamily.Default,
            textAlign = TextAlign.Center,
        )
        // mpv's sub-pos: 100 sits at the bottom margin, 0 at the top; past 100 below it.
        val fraction = (s.position.coerceIn(0, 150) / 100f).coerceAtMost(1.08f)
        val bias = -1f + 2f * fraction
        Box(Modifier.align(androidx.compose.ui.BiasAlignment(0f, bias.coerceIn(-1f, 1f))).padding(horizontal = 12.dp, vertical = if (s.useMargins) (maxHeight * 0.06f) else 4.dp)) {
            val line = T.subtitlingStyling.previewLine
            Box(Modifier.background(parseHex(s.backgroundColor).copy(alpha = s.backgroundOpacity / 100f), RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                if (s.borderSize > 0) Text(line, style = style.copy(color = parseHex(s.borderColor), drawStyle = Stroke(width = s.borderSize * px * 2f * 2.6f, join = androidx.compose.ui.graphics.StrokeJoin.Round)))
                Text(line, style = style.copy(color = parseHex(s.textColor)))
            }
        }
    }
}

/** Fork: a stand-in picture in the theme's own colours: its accent glowing over its surfaces, light enough that a dark outline shows. */
@Composable
private fun frameBrush(): Brush {
    val accent = androidx.compose.material3.MaterialTheme.colorScheme.primary
    val high = com.edde746.plezy.ui.theme.PlezyColors.SurfaceHigh
    val low = androidx.compose.material3.MaterialTheme.colorScheme.background
    return Brush.verticalGradient(listOf(
        androidx.compose.ui.graphics.lerp(high, accent, 0.55f),
        androidx.compose.ui.graphics.lerp(high, accent, 0.25f),
        androidx.compose.ui.graphics.lerp(low, accent, 0.08f),
    ))
}

@Composable
internal fun SubtitlePreviewHeader(modifier: Modifier = Modifier) {
    if (LocalSubtitlePreview.current == null) return
    androidx.compose.foundation.layout.Column(modifier, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        Text(T.sizes.previewLabel, style = androidx.compose.material3.MaterialTheme.typography.labelMedium, color = com.edde746.plezy.ui.theme.PlezyColors.MutedContent)
        SubtitlePreview(null, null, null)
    }
}
