package com.edde746.plezy.presentation.settings

import com.edde746.plezy.settings.sync.MergePlan
import com.edde746.plezy.settings.sync.SettingsSync
import com.edde746.plezy.settings.sync.SyncConfig
import com.edde746.plezy.settings.sync.SyncError
import com.edde746.plezy.strings.T
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** The small, UI-neutral controller for Settings → Backup → Sync. Tokens never leave [SettingsSync]. */
class SettingsSyncStore(
    private val sync: SettingsSync,
    private val reloadLibraries: suspend () -> Unit,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(SettingsSyncUiState())
    /** The state rendered by the settings UI. */
    val state: StateFlow<SettingsSyncUiState> = mutableState.asStateFlow()
    private var prepared: MergePlan? = null

    init { refresh() }

    /** Refreshes configuration and token availability from storage. */
    fun refresh() = scope.launch {
        val config = sync.config()
        mutableState.value = mutableState.value.copy(
            enabled = sync.isEnabled(),
            provider = config?.provider ?: "github",
            baseUrl = config?.baseUrl.orEmpty(),
            owner = config?.owner.orEmpty(),
            repo = config?.repo.orEmpty(),
            branch = config?.branch ?: "main",
            pathPrefix = config?.pathPrefix ?: "couchgoblin",
            hasToken = sync.hasToken(),
        )
    }

    /** Validates and saves the sync configuration. */
    fun save(provider: String, baseUrl: String, owner: String, repo: String, branch: String, pathPrefix: String, token: String?) = runBusy {
        val error = validateSettingsSyncConfig(provider, baseUrl, owner, repo)
        if (error != null) return@runBusy fail(error.message())
        if (token.isNullOrBlank() && !state.value.hasToken) return@runBusy fail(T.settingsSync.enterToken)
        sync.configure(SyncConfig(provider, baseUrl.trim().ifBlank { null }, owner.trim(), repo.trim(), branch.trim().ifBlank { "main" }, pathPrefix.trim().ifBlank { "couchgoblin" }), token)
        prepared = null
        refreshNow(T.settingsSync.tokenSaved)
    }

    /** Tests the saved Git connection. */
    fun testConnection() = runBusy {
        sync.testConnection()
        refreshNow(T.settingsSync.connectionSuccessful)
    }

    /** Pushes local settings to the configured repository. */
    fun push() = runBusy {
        val result = sync.push()
        val conflicts = result.conflicts.size
        refreshNow(if (conflicts == 0) T.settingsSync.pushedChanges(result.pushed.toString()) else T.settingsSync.pushedChangesWithConflicts(result.pushed.toString(), conflicts.toString()))
    }

    /** Fetches a pull preview without applying it. */
    fun preparePull() = runBusy {
        prepared = sync.preview()
        mutableState.value = mutableState.value.copy(preview = prepared!!.preview(), lastResult = null, error = null)
    }

    /** Applies the previously prepared pull preview. */
    fun applyPull() = runBusy {
        val plan = prepared ?: return@runBusy fail(T.settingsSync.preparePullFirst)
        val result = sync.pull(plan)
        reloadLibraries()
        prepared = null
        refreshNow(if (result.blocked.isEmpty()) T.settingsSync.appliedChanges(result.applied.toString()) else T.settingsSync.appliedChangesWithBlocked(result.applied.toString(), result.blocked.size.toString()))
    }

    /** Discards the current pull preview. */
    fun cancelPull() {
        prepared = null
        mutableState.value = mutableState.value.copy(preview = null, error = null)
    }

    /** Disables settings sync. */
    fun disable() = runBusy {
        sync.disable()
        prepared = null
        refreshNow(T.settingsSync.syncTurnedOff)
    }

    private fun runBusy(block: suspend () -> Unit) {
        if (state.value.busy) return
        scope.launch {
            mutableState.value = mutableState.value.copy(busy = true, error = null)
            try { block() }
            catch (error: CancellationException) { throw error }
            catch (error: SyncError) { fail(errorMessage(error)) }
            catch (_: Exception) { fail(T.settingsSync.unexpectedError) }
            finally { mutableState.value = mutableState.value.copy(busy = false) }
        }
    }

    private suspend fun refreshNow(message: String) {
        val config = sync.config()
        mutableState.value = state.value.copy(
            enabled = sync.isEnabled(), provider = config?.provider ?: "github", baseUrl = config?.baseUrl.orEmpty(),
            owner = config?.owner.orEmpty(), repo = config?.repo.orEmpty(), branch = config?.branch ?: "main",
            pathPrefix = config?.pathPrefix ?: "couchgoblin", hasToken = sync.hasToken(), preview = null,
            lastResult = message, error = null,
        )
    }

    private fun fail(message: String) { mutableState.value = state.value.copy(error = message) }

}

/** Fork: shared configuration validation for the Sync page and non-interactive remote API. */
enum class SettingsSyncConfigError {
    PROVIDER, OWNER, REPOSITORY, FORGEJO_URL;

    fun message(): String = when (this) {
        PROVIDER -> T.settingsSync.chooseProvider
        OWNER -> T.settingsSync.ownerRequired
        REPOSITORY -> T.settingsSync.repositoryRequired
        FORGEJO_URL -> T.settingsSync.forgejoUrlRequired
    }
}

fun validateSettingsSyncConfig(provider: String, baseUrl: String, owner: String, repo: String): SettingsSyncConfigError? = when {
    provider !in setOf("github", "forgejo") -> SettingsSyncConfigError.PROVIDER
    owner.isBlank() -> SettingsSyncConfigError.OWNER
    repo.isBlank() -> SettingsSyncConfigError.REPOSITORY
    provider == "forgejo" && baseUrl.isBlank() -> SettingsSyncConfigError.FORGEJO_URL
    else -> null
}

/** Renderable state for the settings sync page. */
data class SettingsSyncUiState(
    val enabled: Boolean = false,
    val provider: String = "github",
    val baseUrl: String = "",
    val owner: String = "",
    val repo: String = "",
    val branch: String = "main",
    val pathPrefix: String = "couchgoblin",
    val hasToken: Boolean = false,
    val busy: Boolean = false,
    val preview: SyncPreview? = null,
    val lastResult: String? = null,
    val error: String? = null,
)

/** A renderable pull preview. */
data class SyncPreview(val rows: List<SyncPreviewRow>)
/** A single row in a renderable pull preview. */
data class SyncPreviewRow(val key: String, val label: String, val from: String, val to: String, val conflict: Boolean = false, val winner: String? = null, val blockedReason: String? = null,
    /** This device's change, which a pull keeps and leaves for the next push: not applied by Apply. */
    val outgoing: Boolean = false)

/** Turns a merge plan into plain-language rows suitable for both Git Sync and snapshot restore previews. */
fun MergePlan.preview(): SyncPreview {
    val rows = linkedMapOf<String, SyncPreviewRow>()
    applies.forEach { rows[it.key] = SyncPreviewRow(it.key, it.key.humanizeSettingKey(), it.from.pretty(), it.to.pretty()) }
    pushes.forEach { rows[it.key] = SyncPreviewRow(it.key, it.key.humanizeSettingKey(), it.from.pretty(), it.to.pretty(), outgoing = true) }
    conflicts.forEach { conflict ->
        val existing = rows[conflict.key]
        rows[conflict.key] = existing?.copy(conflict = true, winner = conflict.winner) ?: SyncPreviewRow(conflict.key, conflict.key.humanizeSettingKey(), conflict.remoteValue.pretty(), conflict.localValue.pretty(), conflict = true, winner = conflict.winner)
    }
    blocked.forEach { rows[it.key] = SyncPreviewRow(it.key, it.key.humanizeSettingKey(), "", "", blockedReason = it.reason) }
    // What Apply changes first, then this device's own changes it keeps.
    return SyncPreview(rows.values.sortedWith(compareBy<SyncPreviewRow> { it.outgoing && !it.conflict }.thenBy { it.key }))
}

/** Human-readable backup JSON; a null entry means the setting will return to its default. */
fun JsonObject?.pretty(): String {
    if (this == null) return T.settingsSync.defaultValue
    val value = this["value"] ?: return toString()
    return when (value) {
        is JsonArray -> "${value.size} items"
        is JsonObject -> "changed"
        is JsonPrimitive -> when {
            value.isString -> value.content
            value.booleanOrNull != null -> if (value.booleanOrNull == true) "On" else "Off"
            value.longOrNull != null -> value.longOrNull.toString()
            else -> value.contentOrNull ?: value.toString()
        }
        else -> value.toString()
    }
}

private fun String.humanizeSettingKey(): String = when (this) {
    "pin_lock_gates" -> "PIN Lock: protected screens"
    else -> split('_').joinToString(" ") { word -> word.replaceFirstChar(Char::uppercase) }
}

private fun errorMessage(error: SyncError): String = when (error) {
    is SyncError.Auth -> T.settingsSync.authenticationFailed
    is SyncError.NotFound -> T.settingsSync.repositoryNotFound
    is SyncError.Network -> T.settingsSync.networkFailed
    is SyncError.Conflict -> T.settingsSync.remoteChanged
    is SyncError.Invalid -> error.message ?: T.settingsSync.checkSettings
}
