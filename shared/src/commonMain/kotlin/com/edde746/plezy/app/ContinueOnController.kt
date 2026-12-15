package com.edde746.plezy.app

import com.edde746.plezy.control.ControlPeer
import com.edde746.plezy.control.HandoffClient
import com.edde746.plezy.control.HandoffCredentialStore
import com.edde746.plezy.control.HandoffPayload
import com.edde746.plezy.control.HandoffResult
import com.edde746.plezy.control.HandoffUnlockResult
import com.edde746.plezy.log.LogRedaction
import com.edde746.plezy.presentation.player.ContinueOnDevice
import com.edde746.plezy.presentation.player.ContinueOnPrompt
import com.edde746.plezy.presentation.player.ContinueOnPromptKind
import com.edde746.plezy.presentation.player.ContinueOnUiState
import com.edde746.plezy.presentation.player.PlayerHandoff
import com.edde746.plezy.strings.T
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Fork: drives the player's "Continue on…" sheet for one server-item playback.
 * Lists LAN CouchGoblin devices from [peers], handles per-peer token pairing and `webUiLock` unlock prompts,
 * sends the current `(serverId, ratingKey, positionMs)` via [client], and stops local playback ([stopLocal])
 * only after the target accepts and starts playback.
 */
internal class ContinueOnController(
    private val peers: StateFlow<List<ControlPeer>>,
    private val credentials: HandoffCredentialStore,
    private val client: HandoffClient,
    private val currentTarget: () -> HandoffPayload?,
    private val stopLocal: () -> Unit,
    private val notify: (text: String, isError: Boolean) -> Unit,
    private val scope: CoroutineScope,
) : PlayerHandoff {
    private val mutableState = MutableStateFlow(ContinueOnUiState())
    override val state: StateFlow<ContinueOnUiState> = mutableState.asStateFlow()

    private var pairedIds: Set<String> = emptySet()
    private var prompt: ContinueOnPrompt? = null
    private var error: String? = null
    private var sendingDeviceId: String? = null
    private var activeJob: Job? = null

    init {
        scope.launch {
            peers.collect { currentPeers ->
                val knownPaired = HashSet<String>()
                for (peer in currentPeers) {
                    if (credentials.token(peer.id) != null) knownPaired += peer.id
                }
                pairedIds = knownPaired
                publish()
            }
        }
    }

    override fun choose(deviceId: String) {
        if (sendingDeviceId != null) return
        val peer = peers.value.firstOrNull { it.id == deviceId }
        if (peer == null) {
            error = T.player.continueOn.deviceUnavailable
            publish()
            return
        }
        error = null
        activeJob?.cancel()
        activeJob = scope.launch {
            val savedToken = credentials.token(peer.id)
            if (savedToken == null) {
                prompt = ContinueOnPrompt(peer.id, peer.name, ContinueOnPromptKind.TOKEN)
                publish()
                return@launch
            }
            sendToPeer(peer, savedToken, credentials.session(peer.id), saveTokenOnAuth = false)
        }
    }

    override fun submitCredential(deviceId: String, value: String) {
        val currentPrompt = prompt ?: return
        if (currentPrompt.deviceId != deviceId || currentPrompt.submitting) return
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            prompt = currentPrompt.copy(
                error = when (currentPrompt.kind) {
                    ContinueOnPromptKind.TOKEN -> T.player.continueOn.tokenRequired
                    ContinueOnPromptKind.UNLOCK -> T.player.continueOn.unlockRequired
                },
            )
            publish()
            return
        }
        val peer = peers.value.firstOrNull { it.id == deviceId }
        if (peer == null) {
            prompt = null
            error = T.player.continueOn.deviceUnavailable
            publish()
            return
        }
        LogRedaction.registerToken(trimmed)
        prompt = currentPrompt.copy(error = null, submitting = true)
        publish()

        activeJob?.cancel()
        activeJob = scope.launch {
            when (currentPrompt.kind) {
                ContinueOnPromptKind.TOKEN -> sendToPeer(peer, trimmed, session = null, saveTokenOnAuth = true)
                ContinueOnPromptKind.UNLOCK -> unlockAndSend(peer, trimmed)
            }
        }
    }

    override fun cancelPrompt() {
        activeJob?.cancel()
        activeJob = null
        sendingDeviceId = null
        prompt = null
        publish()
    }

    override fun onMenuClosed() {
        activeJob?.cancel()
        activeJob = null
        sendingDeviceId = null
        prompt = null
        error = null
        publish()
    }

    private suspend fun unlockAndSend(peer: ControlPeer, credential: String) {
        val token = credentials.token(peer.id)
        if (token == null) {
            prompt = ContinueOnPrompt(peer.id, peer.name, ContinueOnPromptKind.TOKEN, error = T.player.continueOn.tokenRejected(peer.name))
            publish()
            return
        }
        when (val unlocked = client.unlock(peer, token, credential)) {
            is HandoffUnlockResult.Granted -> {
                credentials.saveSession(peer.id, unlocked.session)
                sendToPeer(peer, token, unlocked.session, saveTokenOnAuth = false)
            }
            HandoffUnlockResult.NotRequired -> {
                sendToPeer(peer, token, session = null, saveTokenOnAuth = false)
            }
            is HandoffUnlockResult.Unauthorized -> {
                credentials.clearToken(peer.id)
                pairedIds = pairedIds - peer.id
                prompt = ContinueOnPrompt(peer.id, peer.name, ContinueOnPromptKind.TOKEN, error = T.player.continueOn.tokenRejected(peer.name))
                publish()
            }
            is HandoffUnlockResult.Invalid -> {
                val message = unlocked.retryAfterSeconds?.takeIf { it > 0 }?.let { T.player.continueOn.unlockLocked(it.toString()) }
                    ?: T.player.continueOn.unlockInvalid
                prompt = ContinueOnPrompt(peer.id, peer.name, ContinueOnPromptKind.UNLOCK, error = message)
                publish()
            }
            is HandoffUnlockResult.RateLimited -> {
                val message = unlocked.retryAfterSeconds?.takeIf { it > 0 }?.let { T.player.continueOn.unlockLocked(it.toString()) }
                    ?: unlocked.message.ifBlank { T.player.continueOn.unlockInvalid }
                prompt = ContinueOnPrompt(peer.id, peer.name, ContinueOnPromptKind.UNLOCK, error = message)
                publish()
            }
            is HandoffUnlockResult.Failed -> {
                prompt = ContinueOnPrompt(
                    peer.id,
                    peer.name,
                    ContinueOnPromptKind.UNLOCK,
                    error = unlocked.message.ifBlank { T.player.continueOn.unreachable(peer.name) },
                )
                publish()
            }
        }
    }

    private suspend fun sendToPeer(peer: ControlPeer, token: String, session: String?, saveTokenOnAuth: Boolean) {
        val payload = currentTarget()
        if (payload == null) {
            sendingDeviceId = null
            prompt = null
            error = T.player.continueOn.refused(peer.name)
            publish()
            return
        }
        sendingDeviceId = peer.id
        error = null
        publish()

        val result = try {
            client.send(peer, payload, token, session)
        } finally {
            sendingDeviceId = null
        }

        when (result) {
            is HandoffResult.Success -> {
                if (saveTokenOnAuth) {
                    credentials.saveToken(peer.id, token)
                    pairedIds = pairedIds + peer.id
                }
                prompt = null
                error = null
                publish()
                notify(T.player.continueOn.sent(peer.name), false)
                stopLocal()
            }
            is HandoffResult.Unauthorized -> {
                credentials.clearToken(peer.id)
                pairedIds = pairedIds - peer.id
                prompt = ContinueOnPrompt(
                    peer.id,
                    peer.name,
                    ContinueOnPromptKind.TOKEN,
                    error = T.player.continueOn.tokenRejected(peer.name),
                )
                publish()
            }
            is HandoffResult.SessionRequired -> {
                // The bearer token itself was accepted; keep it and ask for the web-lock PIN/password.
                if (saveTokenOnAuth) {
                    credentials.saveToken(peer.id, token)
                    pairedIds = pairedIds + peer.id
                }
                credentials.clearSession(peer.id)
                prompt = ContinueOnPrompt(peer.id, peer.name, ContinueOnPromptKind.UNLOCK)
                publish()
            }
            is HandoffResult.NoServerAccess -> {
                if (saveTokenOnAuth) {
                    credentials.saveToken(peer.id, token)
                    pairedIds = pairedIds + peer.id
                }
                prompt = null
                error = T.player.continueOn.noServerAccess(peer.name)
                publish()
            }
            is HandoffResult.ItemNotFound -> {
                if (saveTokenOnAuth) {
                    credentials.saveToken(peer.id, token)
                    pairedIds = pairedIds + peer.id
                }
                prompt = null
                error = T.player.continueOn.itemNotFound(peer.name)
                publish()
            }
            is HandoffResult.Refused -> {
                if (saveTokenOnAuth) {
                    credentials.saveToken(peer.id, token)
                    pairedIds = pairedIds + peer.id
                }
                prompt = null
                error = result.message.ifBlank { T.player.continueOn.refused(peer.name) }
                publish()
            }
            is HandoffResult.Unreachable -> {
                val activePrompt = prompt
                if (activePrompt != null && activePrompt.deviceId == peer.id) {
                    prompt = activePrompt.copy(error = T.player.continueOn.unreachable(peer.name), submitting = false)
                } else {
                    prompt = null
                    error = T.player.continueOn.unreachable(peer.name)
                }
                publish()
            }
        }
    }

    private fun publish() {
        val sendingId = sendingDeviceId
        val rows = peers.value.map { peer ->
            val paired = peer.id in pairedIds
            val detail = when {
                sendingId == peer.id -> T.player.continueOn.sending(peer.name)
                else -> listOfNotNull(peer.platform, if (paired) T.player.continueOn.paired else null).joinToString(" · ").ifEmpty { peer.host }
            }
            ContinueOnDevice(
                id = peer.id,
                name = peer.name,
                detail = detail,
                kind = peer.kind,
                paired = paired,
                sending = sendingId == peer.id,
            )
        }
        mutableState.value = ContinueOnUiState(
            devices = rows,
            prompt = prompt,
            error = error,
            sendingDeviceId = sendingId,
        )
    }
}
