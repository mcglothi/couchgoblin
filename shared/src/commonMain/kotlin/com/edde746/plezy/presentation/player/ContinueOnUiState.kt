package com.edde746.plezy.presentation.player

import com.edde746.plezy.presentation.cast.CastDeviceKind
import kotlinx.coroutines.flow.StateFlow

/** Fork: one LAN CouchGoblin device listed in the player's "Continue on…" sheet. */
data class ContinueOnDevice(
    val id: String,
    val name: String,
    val detail: String,
    val kind: CastDeviceKind? = null,
    val paired: Boolean = false,
    val sending: Boolean = false,
)

/** Fork: credential requested inline when a target device requires pairing or web-lock unlock. */
enum class ContinueOnPromptKind {
    TOKEN,
    UNLOCK,
}

/** Fork: inline credential prompt inside the "Continue on…" sheet. */
data class ContinueOnPrompt(
    val deviceId: String,
    val deviceName: String,
    val kind: ContinueOnPromptKind,
    val error: String? = null,
    val submitting: Boolean = false,
)

/** Fork: UI state for the player's "Continue on…" sheet. */
data class ContinueOnUiState(
    val devices: List<ContinueOnDevice> = emptyList(),
    val prompt: ContinueOnPrompt? = null,
    val error: String? = null,
    val sendingDeviceId: String? = null,
)

/** Fork: player-to-app bridge for "Continue on another device". Main thread. */
interface PlayerHandoff {
    val state: StateFlow<ContinueOnUiState>

    fun choose(deviceId: String)

    fun submitCredential(deviceId: String, value: String)

    fun cancelPrompt()

    fun onMenuClosed()
}
