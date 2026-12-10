package com.edde746.plezy.ui.settings

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Typeface
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle

/** Fork: the system's face of [family], found by name. */
internal actual fun previewFontFamily(family: String, file: String?): FontFamily? =
    runCatching { FontMgr.default.matchFamilyStyle(family, FontStyle.NORMAL)?.let { FontFamily(Typeface(it)) } }.getOrNull()
