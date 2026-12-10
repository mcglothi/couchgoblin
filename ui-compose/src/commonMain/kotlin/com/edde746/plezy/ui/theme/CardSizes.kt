package com.edde746.plezy.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.edde746.plezy.presentation.layout.CardShape
import com.edde746.plezy.presentation.theme.Appearance

/** Fork: the surface whose independently sized cards are being composed; nested detail grids use library sizes. */
internal val LocalCardSurface = staticCompositionLocalOf { "library" }

/** Fork: relative to existing density and form factor defaults; no saved override means exactly the current size. */
@Composable
internal fun cardSizeFactor(shape: CardShape, appearance: Appearance = LocalAppearance.current): Float {
    val shapeKey = if (shape == CardShape.WIDE) "landscape" else "poster"
    return (appearance.surfaceCardSizes["${LocalCardSurface.current}.$shapeKey"] ?: 100).coerceIn(75, 150) / 100f
}
