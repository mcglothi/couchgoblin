package com.edde746.plezy.presentation.settings

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.log.Log
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.backup.BackupDestinations
import com.edde746.plezy.settings.backup.BackupError
import com.edde746.plezy.settings.backup.BackupScheduler
import com.edde746.plezy.settings.backup.BackupService
import com.edde746.plezy.settings.backup.DestinationConfig
import com.edde746.plezy.settings.backup.DestinationKind
import com.edde746.plezy.settings.backup.RestorePlan
import com.edde746.plezy.settings.backup.SecretsSummary
import com.edde746.plezy.settings.backup.SnapshotInfo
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
import kotlin.random.Random
import kotlin.time.Instant

/** Fork: UI-neutral state and actions for Settings → Backup & Sync. Sensitive values never enter [state]. */
class BackupStore(
    private val destinations: BackupDestinations,
    private val service: BackupService,
    private val scheduler: BackupScheduler,
    private val settings: DeviceSettingsRepository,
    private val gitSync: SettingsSync,
    @Suppress("unused") private val gitStore: SettingsSyncStore,
    private val reloadLibraries: suspend () -> Unit,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(BackupUiState())
    /** State consumed by the Backup & Sync page. It deliberately contains no token, password or passphrase. */
    val state: StateFlow<BackupUiState> = mutableState.asStateFlow()

    private var restore: RestorePlan? = null
    private var gitRestore: com.edde746.plezy.settings.sync.MergePlan? = null
    private var restoreDestination: String? = null

    init { refresh() }

    /** Reloads destination, last-backup and Git configuration summaries. */
    fun refresh() = launch { load() }

    private suspend fun load() {
        val autoDestination = settings.value(AppSettings.backupAutoDestination)
        val configured = destinations.list().map { destinationUi(it, autoDestination) }
        val git = gitSync.config()
        val gitEnabled = gitSync.isEnabled() && git != null
        val all = if (git != null && gitEnabled) configured + DestinationUi("git", DestinationKind.GIT, T.backup.git, git.label(), true, autoDestination == "git") else configured
        val last = service.lastBackup()?.let { LastBackupUi(it.at, it.label) }
        mutableState.value = state.value.copy(
            lastBackup = last,
            destinations = all,
            gitConfigured = gitEnabled,
            gitLabel = git?.label(),
            schedule = settings.value(AppSettings.backupSchedule),
            autoDestinationId = autoDestination,
            error = null,
        )
    }

    /** Starts the guided form for a new destination. Git uses its own setup form. */
    fun addDestination(kind: DestinationKind) {
        mutableState.value = state.value.copy(view = BackupView.Setup(kind, 1, values = defaults(kind)), error = null, message = null)
    }

    /** Starts the guided form populated with a saved destination. */
    fun editDestination(id: String) = launch {
        val config = destinations.get(id) ?: return@launch
        mutableState.value = state.value.copy(view = BackupView.Setup(config.kind, 1, config.id, config.fields + ("label" to config.label)), error = null)
    }

    /** Replaces the safe form values and proceeds to the next step. */
    fun setupNext(values: Map<String, String>) {
        val setup = state.value.view as? BackupView.Setup ?: return
        mutableState.value = state.value.copy(view = setup.copy(step = (setup.step + 1).coerceAtMost(3), values = values, error = null))
    }

    /** Goes to the preceding setup step without losing entered safe form values. */
    fun setupBack(values: Map<String, String>) {
        val setup = state.value.view as? BackupView.Setup ?: return
        if (setup.step <= 1) showMain() else mutableState.value = state.value.copy(view = setup.copy(step = setup.step - 1, values = values, error = null))
    }

    /** Saves a destination and tests it immediately. [secret] is used only for this call and is never retained in state. */
    fun saveSetup(values: Map<String, String>, secret: String?) = runBusy {
        val setup = state.value.view as? BackupView.Setup ?: return@runBusy
        if (setup.kind == DestinationKind.GIT) {
            val config = SyncConfig(
                values["provider"].orEmpty().ifBlank { "github" }, values["baseUrl"]?.trim()?.ifBlank { null },
                values["owner"].orEmpty(), values["repo"].orEmpty(), values["branch"].orEmpty().ifBlank { "main" },
                values["prefix"].orEmpty().ifBlank { "couchgoblin" },
            )
            gitSync.configure(config, secret)
            gitSync.testConnection()
            refreshMain(T.backup.saved)
            return@runBusy
        }
        val id = setup.editingId ?: "${setup.kind.id}-${Random.nextInt().toUInt().toString(16)}"
        val config = DestinationConfig(id, setup.kind, values["label"].orEmpty(), values.filterKeys { it != "label" })
        destinations.save(config, secret?.takeIf { it.isNotBlank() })
        try {
            destinations.create(config).check()
            refreshMain(T.backup.saved)
        } catch (e: BackupError) {
            // It is saved intentionally: credentials or a NAS may be temporarily unavailable. Keep every safe field.
            mutableState.value = state.value.copy(view = setup.copy(step = 3, editingId = id, values = values, error = T.backup.savedButUnreachable(errorMessage(e))))
        }
    }

    /** Re-tests a saved destination without changing its form. */
    fun retrySetup() = runBusy {
        val setup = state.value.view as? BackupView.Setup ?: return@runBusy
        saveSetupNow(setup)
    }

    private suspend fun saveSetupNow(setup: BackupView.Setup) {
        val config = destinations.get(requireNotNull(setup.editingId)) ?: return
        destinations.create(config).check()
        refreshMain(T.backup.connectionSuccessful)
    }

    /** Removes a non-device destination. Git removal turns off Git sync. */
    fun removeDestination(id: String) = runBusy {
        if (id == "git") gitSync.disable() else destinations.remove(id)
        refreshMain(T.backup.removed)
    }

    /** Opens the destination picker for a new snapshot. */
    fun startBackup() { mutableState.value = state.value.copy(view = BackupView.BackUp, error = null, message = null) }

    /** Creates a snapshot, or pushes the existing Git sync document for the Git choice. */
    fun backUpNow(destinationId: String, includeSignIns: Boolean, passphrase: String?, confirm: String?) = runBusy {
        if (includeSignIns && (passphrase == null || passphrase.length < 8)) return@runBusy fail(T.backup.passphraseTooShort)
        if (includeSignIns && passphrase != confirm) return@runBusy fail(T.backup.passphrasesDoNotMatch)
        if (destinationId == "git") {
            gitSync.push()
            refreshMain(T.backup.backupComplete)
            return@runBusy
        }
        val config = destinations.get(destinationId) ?: return@runBusy fail(T.backup.destinationMissing)
        service.backUp(destinations.create(config), config.id, config.label, passphrase.takeIf { includeSignIns })
        refreshMain(T.backup.backupComplete)
    }

    /** Opens source selection for restoring a snapshot. */
    fun startRestore() { mutableState.value = state.value.copy(view = BackupView.RestorePick, error = null, message = null) }

    /** Lists source snapshots, or prepares the existing Git pull preview. */
    fun pickRestoreSource(destinationId: String) = runBusy {
        if (destinationId == "git") {
            gitRestore = gitSync.preview()
            restore = null
            mutableState.value = state.value.copy(view = BackupView.RestorePreview(gitRestore!!.preview().rows, false, null, 0, "", null, true))
            return@runBusy
        }
        val config = destinations.get(destinationId) ?: return@runBusy fail(T.backup.destinationMissing)
        restoreDestination = destinationId
        val snapshots = destinations.create(config).list().sortedByDescending { it.createdAt }
        mutableState.value = state.value.copy(view = BackupView.Snapshots(config.label, snapshots), error = null)
    }

    /** Reads a selected snapshot and builds its setting-change preview. */
    fun pickSnapshot(id: String) = runBusy {
        val destinationId = restoreDestination ?: return@runBusy fail(T.backup.destinationMissing)
        val config = destinations.get(destinationId) ?: return@runBusy fail(T.backup.destinationMissing)
        val plan = service.prepareRestore(destinations.create(config).read(id))
        restore = plan
        gitRestore = null
        mutableState.value = state.value.copy(view = BackupView.RestorePreview(plan.merge.preview().rows, plan.hasSecrets, null,
            plan.skippedDeviceClassKeys, plan.deviceName, plan.createdAt, false), error = null)
    }

    /** Opens encrypted sign-ins for the current preview. The passphrase is never saved in [state]. */
    fun unlockSecrets(passphrase: String) = runBusy {
        val plan = restore ?: return@runBusy
        try {
            val summary = service.previewSecrets(plan, passphrase)
            val preview = state.value.view as? BackupView.RestorePreview ?: return@runBusy
            mutableState.value = state.value.copy(view = preview.copy(secretsSummary = summary), error = null)
        } catch (e: BackupError.WrongPassphrase) { fail(T.backup.wrongPassphrase) }
    }

    /** Applies the currently shown restore preview and refreshes library metadata. */
    fun applyRestore(includeSignIns: Boolean, passphrase: String?) = runBusy {
        val message = if (gitRestore != null) {
            val result = gitSync.pull(requireNotNull(gitRestore))
            T.backup.restoredSettings(result.applied.toString())
        } else {
            val result = service.applyRestore(requireNotNull(restore), passphrase.takeIf { includeSignIns })
            buildString {
                append(T.backup.restoredSettings(result.settingsApplied.toString()))
                result.secrets?.let { append(" · ").append(T.backup.restoredSignIns) }
            }
        }
        reloadLibraries()
        restore = null; gitRestore = null; restoreDestination = null
        mutableState.value = state.value.copy(view = BackupView.Done(message), message = null, error = null)
    }

    /** Selects off, daily, or on-change automatic snapshots and restarts the scheduler. */
    fun setSchedule(value: String) = runBusy {
        settings.set(AppSettings.backupSchedule, value)
        scheduler.start()
        mutableState.value = state.value.copy(schedule = value)
    }

    /** Selects the destination automatic, settings-only snapshots use. */
    fun setAutoDestination(id: String?) = runBusy {
        settings.set(AppSettings.backupAutoDestination, id)
        mutableState.value = state.value.copy(autoDestinationId = id)
    }

    /** Returns from a subview to the guided page's main screen. */
    fun showMain() = launch { refreshMain(null) }

    private suspend fun refreshMain(message: String?) {
        load()
        mutableState.value = state.value.copy(view = BackupView.Main, message = message, error = null)
    }

    private fun destinationUi(config: DestinationConfig, autoDestination: String?): DestinationUi = DestinationUi(
        config.id, config.kind, config.label,
        when (config.kind) {
            DestinationKind.DEVICE -> T.backup.thisDeviceDescription
            DestinationKind.SMB -> "smb://${config.fields["host"].orEmpty()}/${config.fields["share"].orEmpty()}/${config.fields["folder"].orEmpty()}"
            DestinationKind.WEBDAV -> config.fields["url"].orEmpty()
            DestinationKind.LAN -> config.fields["host"].orEmpty()
            DestinationKind.GIT -> ""
        }, config.kind != DestinationKind.LAN, config.id == autoDestination,
    )

    private fun defaults(kind: DestinationKind): Map<String, String> = when (kind) {
        DestinationKind.SMB -> mapOf("label" to "NAS backups", "folder" to "CouchGoblin")
        DestinationKind.GIT -> mapOf("provider" to "github", "branch" to "main", "prefix" to "couchgoblin")
        else -> emptyMap()
    }

    private fun SyncConfig.label() = "${provider.replaceFirstChar(Char::uppercase)} · $owner/$repo"
    private fun launch(block: suspend () -> Unit) { if (!state.value.busy) scope.launch { block() } }
    private fun runBusy(block: suspend () -> Unit) {
        if (state.value.busy) return
        scope.launch {
            mutableState.value = state.value.copy(busy = true, error = null)
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: BackupError) { fail(errorMessage(e)) }
            catch (e: SyncError) { fail(errorMessage(e)) }
            catch (e: Exception) {
                // The exception names the failure; it never carries a passphrase or a field value.
                Log.w("BackupStore", e) { "a Backup & Sync action failed" }
                fail(T.backup.unexpectedError)
            }
            finally { mutableState.value = state.value.copy(busy = false) }
        }
    }
    private fun fail(message: String) { mutableState.value = state.value.copy(error = message) }
}

/** The safe, renderable state for [BackupStore]. */
data class BackupUiState(
    val lastBackup: LastBackupUi? = null,
    val destinations: List<DestinationUi> = emptyList(),
    val gitConfigured: Boolean = false,
    val gitLabel: String? = null,
    val schedule: String = "off",
    val autoDestinationId: String? = null,
    val view: BackupView = BackupView.Main,
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

/** A destination as presented to a UI; it never has credentials. */
data class DestinationUi(val id: String, val kind: DestinationKind, val label: String, val subtitle: String, val writable: Boolean, val isAuto: Boolean)
/** [at] as the device's local date and minute, e.g. `2026-12-11 10:35`, for backup rows. */
fun backupTimeText(at: Instant): String {
    val millis = at.toEpochMilliseconds()
    val (year, month, day) = localDate(millis)
    fun pad(value: Int) = value.toString().padStart(2, '0')
    return "$year-${pad(month)}-${pad(day)} ${localTimeOfDay(millis).take(5)}"
}

/** A successful backup summary. */
data class LastBackupUi(val at: Instant, val destinationLabel: String) {
    val timeText: String get() = backupTimeText(at)
}

/** The Backup & Sync page's navigation state. */
sealed interface BackupView {
    data object Main : BackupView
    data class Setup(val kind: DestinationKind, val step: Int, val editingId: String? = null, val values: Map<String, String> = emptyMap(), val error: String? = null) : BackupView
    data object BackUp : BackupView
    data object RestorePick : BackupView
    data class Snapshots(val destinationLabel: String, val snapshots: List<SnapshotInfo>) : BackupView
    data class RestorePreview(val rows: List<SyncPreviewRow>, val hasSecrets: Boolean, val secretsSummary: SecretsSummary?, val skippedDeviceClassKeys: Int, val deviceName: String, val date: Instant?, val git: Boolean) : BackupView
    data class Done(val message: String) : BackupView
}

private fun errorMessage(error: BackupError): String = when (error) {
    is BackupError.Auth -> T.backup.authenticationFailed
    is BackupError.NotFound -> T.backup.destinationNotFound
    is BackupError.Network -> T.backup.networkFailed
    is BackupError.NotWritable -> T.backup.notWritable
    is BackupError.WrongPassphrase -> T.backup.wrongPassphrase
    is BackupError.Unsupported -> T.backup.unsupported
    is BackupError.Invalid -> error.message ?: T.backup.checkDetails
}

private fun errorMessage(error: SyncError): String = when (error) {
    is SyncError.Auth -> T.backup.authenticationFailed
    is SyncError.NotFound -> T.backup.destinationNotFound
    is SyncError.Network -> T.backup.networkFailed
    is SyncError.Conflict -> T.backup.remoteChanged
    is SyncError.Invalid -> error.message ?: T.backup.checkDetails
}
