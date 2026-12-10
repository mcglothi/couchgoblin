package com.edde746.plezy.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap

/** Fork: platform PNG decoding, performed once for the shared CouchGoblin mark. */
internal expect fun decodeBrandPng(bytes: ByteArray): ImageBitmap

private val logo by lazy(LazyThreadSafetyMode.NONE) { decodeBrandPng(CouchGoblinPng) }

/** Fork: the raster CouchGoblin mark used by About, onboarding and the sidebar. */
@Composable
internal fun CouchGoblinLogo(modifier: Modifier = Modifier) {
    Image(logo, contentDescription = null, modifier = modifier)
}
