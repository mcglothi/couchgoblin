package com.edde746.plezy.ui.settings

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/** Fork: the system font's own file; Android finds no family by name. */
internal actual fun previewFontFamily(family: String, file: String?): FontFamily? =
    file?.let { runCatching { FontFamily(Font(File(it))) }.getOrNull() }
