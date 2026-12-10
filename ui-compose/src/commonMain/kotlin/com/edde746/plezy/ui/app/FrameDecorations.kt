package com.edde746.plezy.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import com.edde746.plezy.presentation.theme.base16.Base16Scheme

/** Fork: Transient root palette, retained across navigation and never written by focus. */
internal class ThemePreviewState {
    var scheme by mutableStateOf<Base16Scheme?>(null)
    var accent by mutableStateOf<Long?>(null)
    var texture by mutableStateOf<String?>(null)
    var glow by mutableStateOf<Boolean?>(null)
    var pendingSave by mutableStateOf(false)
    fun clear() { pendingSave = false; scheme = null; accent = null; texture = null; glow = null }
}
internal val LocalThemePreview = staticCompositionLocalOf { ThemePreviewState() }

/** Fork: One cached tiled texture and two corner gradients, without blur or per-card layers. */
@Composable
internal fun Modifier.frameDecorations(enabled: Boolean, texture: String, glow: Boolean, accent: Color, text: Color): Modifier {
    val density = LocalDensity.current
    val tileSize = with(density) { 24.dp.roundToPx() }.coerceAtLeast(1)
    val brush = remember(enabled, texture, text, tileSize) {
    val tile = if (enabled && texture != "none") ImageBitmap(tileSize, tileSize).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.scale(tileSize / 24f, tileSize / 24f)
        // Fork: strong enough to read from a couch.
        val paint = Paint().apply { color = text.copy(alpha = 0.13f) }
        when (texture) {
            "dots" -> canvas.drawCircle(Offset(3f, 3f), 1.6f, paint)
            "grid" -> { canvas.drawRect(0f, 0f, 24f, 1f, paint); canvas.drawRect(0f, 0f, 1f, 24f, paint) }
            "scanlines" -> for (y in 0..20 step 4) canvas.drawRect(0f, y.toFloat(), 24f, y + 1f, paint)
        }
    } else null
    tile?.let { ShaderBrush(ImageShader(it, TileMode.Repeated, TileMode.Repeated)) }
    }
    val decoration = remember(enabled, brush, glow, accent) { Modifier.drawWithCache {
    val radius = (size.minDimension * .8f).coerceAtLeast(1f)
    val start = if (enabled && glow && size.minDimension > 0) Brush.radialGradient(listOf(accent.copy(alpha = .09f), Color.Transparent), Offset.Zero, radius) else null
    val end = if (start != null) Brush.radialGradient(listOf(accent.copy(alpha = .07f), Color.Transparent), Offset(size.width, size.height), radius) else null
    onDrawBehind {
        if (enabled) {
            if (start != null && end != null) { drawRect(start); drawRect(end) }
            if (brush != null) drawRect(brush)
        }
    }
} }
    return then(decoration)
}
