package com.edde746.plezy.settings

import kotlinx.serialization.Serializable

/** Device-local authentication required after pairing before the LAN web UI may operate. */
@Serializable
enum class WebUiLockMode { NONE, APP_PIN, PASSWORD }
