package com.edde746.plezy.desktop.updates

import com.edde746.plezy.ui.updates.PlatformUpdates
import com.edde746.plezy.updates.Installation

/**
 * CouchGoblin's desktop releases use the shared GitHub tag checker. The upstream Windows appcast identity is retained
 * only for compatibility and must never be used to update this fork.
 */
internal fun desktopUpdates(): PlatformUpdates = PlatformUpdates(Installation.Other)
