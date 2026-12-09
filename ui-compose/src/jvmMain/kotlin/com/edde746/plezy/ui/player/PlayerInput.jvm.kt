@file:OptIn(ExperimentalComposeUiApi::class)

package com.edde746.plezy.ui.player

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerIcon
import com.edde746.plezy.input.KeySource
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

internal actual fun PointerEvent.platformClickCount(): Int = awtEventOrNull?.clickCount?.coerceAtLeast(1) ?: 1

/** Fork: Offscreen renderers have no cursor to hide and cannot allocate an AWT custom cursor. */
internal actual val HiddenPointerIcon: PointerIcon by lazy {
    if (GraphicsEnvironment.isHeadless()) return@lazy PointerIcon.Default
    PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "hidden"))
}

// The desktop's keys come from its keyboard.
internal actual fun KeyEvent.inputSource(): KeySource = KeySource.KEYBOARD
