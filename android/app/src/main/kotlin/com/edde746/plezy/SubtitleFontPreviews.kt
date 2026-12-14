package com.edde746.plezy

import android.graphics.fonts.SystemFonts
import android.os.Build
import android.util.Log
import dev.edde746.mpv.engine.FontFaces
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Fork: the system font files of each subtitle font family, for the font page's samples (AndroidPlatform's
 * subtitleFontPreviewFile). The scan is upstream mpv-engine's AndroidSubtitleFonts', whose map is private there; read
 * once, on first use.
 */
internal object SubtitleFontPreviews {
    private const val TAG = "SubtitleFontPreviews"
    private const val SYSTEM_FONTS = "/system/fonts"
    private val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc", "otc")
    private val STYLED = listOf("bold", "italic", "light", "thin", "black", "medium")

    private val system: Map<String, List<File>> by lazy { readSystemFonts() }

    /** A file of [family]'s regular face (one whose name names no weight or slant), else its first; null: none. */
    fun previewFile(family: String): String? {
        val files = system[family].orEmpty()
        return (files.firstOrNull { file -> STYLED.none { it in file.name.lowercase() } } ?: files.firstOrNull())?.path
    }

    private fun readSystemFonts(): Map<String, List<File>> {
        val files = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            SystemFonts.getAvailableFonts().mapNotNull { it.file }.distinct()
        } else {
            File(SYSTEM_FONTS).listFiles { file -> file.extension.lowercase() in FONT_EXTENSIONS }.orEmpty().toList()
        }
        val families = HashMap<String, MutableList<File>>()
        for (file in files) {
            val faces = try {
                RandomAccessFile(file, "r").use { font ->
                    FontFaces.read { offset, length ->
                        if (offset >= font.length()) return@read ByteArray(0)
                        val bytes = ByteArray(minOf(length.toLong(), font.length() - offset).toInt())
                        font.seek(offset)
                        font.readFully(bytes)
                        bytes
                    }
                }
            } catch (e: IOException) {
                Log.w(TAG, "Couldn't read the system font $file: ${e.message}")
                continue
            }
            for (family in faces.map { it.family }.distinct()) families.getOrPut(family) { mutableListOf() } += file
        }
        return families
    }
}
