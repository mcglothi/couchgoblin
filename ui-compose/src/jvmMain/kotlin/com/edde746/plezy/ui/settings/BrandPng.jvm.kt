package com.edde746.plezy.ui.settings

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap

/** Fork: decodes the bundled CouchGoblin raster on this platform. */
internal actual fun decodeBrandPng(bytes: ByteArray): ImageBitmap = org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
