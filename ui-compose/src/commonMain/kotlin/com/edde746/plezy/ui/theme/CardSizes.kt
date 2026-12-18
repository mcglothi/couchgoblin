package com.edde746.plezy.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.presentation.theme.Appearance

/** Fork: the surface whose independently sized cards are being composed; nested detail grids use library sizes. */
internal val LocalHomeRowScale = staticCompositionLocalOf { 100 }
internal val LocalCardSurface = staticCompositionLocalOf { "library" }

/** Fork: relative to existing density and form factor defaults; no saved override means exactly the current size. */
@Composable
internal fun cardSizeFactor(shape: CardShape, appearance: Appearance = LocalAppearance.current): Float {
    val shapeKey = if (shape == CardShape.WIDE) "landscape" else "poster"
    val surface = LocalCardSurface.current
    val size = (appearance.surfaceCardSizes["$surface.$shapeKey"] ?: 100).coerceIn(75, 150) / 100f
    // Fork: library density, higher = more and smaller cards per row.
    val density = if (surface == "library") (appearance.surfaceCardSizes["library.density"] ?: 100).coerceIn(50, 200) / 100f else 1f
    return size / density * (LocalHomeRowScale.current / 100f)
}

/** Fork: the gap between grid cards: the Sizes slider's dp, else the device's gutter (rows use the same). */
@Composable
internal fun gridGap(appearance: Appearance = LocalAppearance.current): androidx.compose.ui.unit.Dp {
    appearance.surfaceCardSizes["grid.gap"]?.let { return it.coerceIn(0, 32).dp }
    return LocalPlezyDimens.current.gutter

}
