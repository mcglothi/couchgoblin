package com.edde746.plezy.ui.settings

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Fork: decodes the bundled CouchGoblin raster on this platform. */
internal actual fun decodeBrandPng(bytes: ByteArray): ImageBitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
