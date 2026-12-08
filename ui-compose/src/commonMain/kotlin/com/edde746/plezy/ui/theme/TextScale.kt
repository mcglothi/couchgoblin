package com.edde746.plezy.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.isSpecified

/** Fork: [this] style with its font size and line height [factor] times the theme's ([Appearance.textScales]). */
internal fun TextStyle.scaledBy(factor: Float): TextStyle = if (factor == 1f) {
    this
} else {
    copy(
        fontSize = if (fontSize.isSpecified) fontSize * factor else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * factor else lineHeight,
    )
}

/** Fork: [this] style at the user's description text size. */
@Composable
internal fun TextStyle.asDescription(): TextStyle = scaledBy(LocalAppearance.current.textScales.descriptions)

/**
 * Fork: [content] with every sp [factor] times larger (the density's font scale), dp sizes unchanged: a region of the
 * interface at a text size of its own.
 */
@Composable
internal fun ScaledText(factor: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * factor), content = content)
}
