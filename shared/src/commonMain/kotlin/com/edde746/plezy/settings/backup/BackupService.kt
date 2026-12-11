package com.edde746.plezy.settings.backup

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.log.Log
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.export.SettingsBackup
import com.edde746.plezy.settings.sync.Change
import com.edde746.plezy.settings.sync.Ledger
import com.edde746.plezy.settings.sync.LocalEntry
import com.edde746.plezy.settings.sync.MergePlan
import com.edde746.plezy.settings.sync.RemoteDoc
import com.edde746.plezy.settings.sync.RemoteEntry
import com.edde746.plezy.settings.sync.SyncDeviceClass
import com.edde746.plezy.settings.sync.SyncKeys
import com.edde746.plezy.settings.sync.SyncLockGates
import com.edde746.plezy.settings.sync.SyncMerge
import com.edde746.plezy.settings.sync.gateEntry
import com.edde746.plezy.settings.sync.syncableGates
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Instant

/** The local record of a successful snapshot write. */
data class LastBackup(val at: Instant, val destinationId: String, val label: String, val snapshotId: String)

/** A restore that has been decoded and compared, but not applied. */
data class RestorePlan(
    val merge: MergePlan,
    val hasSecrets: Boolean,
    val deviceName: String,
    val deviceClass: String,
    val createdAt: Instant,
    val skippedDeviceClassKeys: Int,
    internal val secretsEnvelope: JsonObject? = null,
)

/** What applying a restore changed; [unlockPinLock] tells the UI why gate choices were not applied. */
data class RestoreResult(val settingsApplied: Int, val secrets: SecretsSummary? = null, val unlockPinLock: Boolean = false)

/** Fork: UI-neutral Backup & Sync snapshot creation, restore planning, and restore application. */
class BackupService(
    private val backup: SettingsBackup,
    private val settings: DeviceSettingsRepository,
    private val gates: SyncLockGates,
    private val secretsBundle: SecretsBundle,
    private val deviceClass: SyncDeviceClass,
    private val deviceName: suspend () -> String,
    private val appVersion: String,
    private val platform: String,
    private val clock: Clock,
    private val keep: Int = 10,
    private val iterations: Int = BackupCrypto.DEFAULT_ITERATIONS,
    internal val allowWeakIterations: Boolean = false,
) {
    /** Creates a device-settings snapshot, optionally including encrypted sign-ins. */
    suspend fun snapshot(passphrase: String? = null): ByteArray = snapshot(passphrase, clock.now(), deviceName())

    private suspend fun snapshot(passphrase: String?, at: Instant, name: String): ByteArray {
        checkPassphrase(passphrase)
        val prefs = backup.deviceEntries().filter { SyncKeys.allowed(it.key, backup) }.toMutableMap()
        val gateValues = syncableGates(gates.current())
        if (gateValues.isNotEmpty()) prefs[SyncKeys.PIN_LOCK_GATES] = gateEntry(gateValues)
        val envelope = passphrase?.let { BackupCrypto.encrypt(secretsBundle.collect(), it, iterations, allowWeakIterations) }
        return BackupSnapshot(JsonObject(prefs), appVersion, at, platform, name, deviceClass.id, envelope).encode()
    }

    /** Writes a snapshot, prunes only this device's old snapshots, and remembers the successful write locally. */
    suspend fun backUp(destination: BackupDestination, destinationId: String, label: String, passphrase: String? = null): SnapshotInfo {
        if (!destination.writable) throw BackupError.NotWritable()
        val at = clock.now()
        val name = deviceName()
        val bytes = snapshot(passphrase, at, name)
        val info = destination.write(SnapshotInfo(SnapshotNames.name(deviceClass.id, name, at), at, SnapshotNames.slug(name), deviceClass.id), bytes)
        try {
            SnapshotNames.pruned(destination.list(), deviceClass.id, name, keep).forEach { destination.delete(it.id) }
        } catch (e: Throwable) {
            Log.w("backup", e) { "Could not prune old snapshots" }
        }
        settings.set(AppSettings.backupLast, buildJsonObject {
            put("at", at.toString()); put("destinationId", destinationId); put("label", label); put("snapshotId", info.id)
        })
        return info
    }

    /** The last successful local backup, if its local record still reads. */
    suspend fun lastBackup(): LastBackup? = settings.value(AppSettings.backupLast)?.let { value ->
        val at = value.string("at")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@let null
        val destinationId = value.string("destinationId") ?: return@let null
        val label = value.string("label") ?: return@let null
        val snapshotId = value.string("snapshotId") ?: return@let null
        LastBackup(at, destinationId, label, snapshotId)
    }

    /** Validates a snapshot and turns its setting changes into a local-only apply plan. */
    suspend fun prepareRestore(bytes: ByteArray): RestorePlan {
        val snapshot = BackupSnapshot.decode(bytes)
        val current = backup.deviceEntries().filter { SyncKeys.allowed(it.key, backup) }.toMutableMap()
        val currentGates = syncableGates(gates.current())
        if (currentGates.isNotEmpty()) current[SyncKeys.PIN_LOCK_GATES] = gateEntry(currentGates)
        val crossClass = snapshot.deviceClass.isNotBlank() && snapshot.deviceClass != deviceClass.id
        var skipped = 0
        val remote = snapshot.prefs.mapNotNull { (key, value) ->
            if (!SyncKeys.allowed(key, backup) || value !is JsonObject) null
            else if (crossClass && key in SyncKeys.DEVICE_CLASS_KEYS) { skipped++; null }
            else key to RemoteEntry(value, snapshot.exportedAt)
        }.toMap()
        val local = current.mapValues { LocalEntry(it.value) }
        val base = Ledger(current.mapValues { RemoteEntry(it.value, Instant.DISTANT_PAST) })
        val doc = RemoteDoc(snapshot.exportedAt, snapshot.deviceName, remote)
        val merged = SyncMerge.merge(base, local, doc, clock.now())
        return RestorePlan(merged, snapshot.secrets != null, snapshot.deviceName, snapshot.deviceClass, snapshot.exportedAt, skipped, snapshot.secrets)
    }

    /** Decrypts the optional sign-in bundle for a restore preview. */
    suspend fun previewSecrets(plan: RestorePlan, passphrase: String): SecretsSummary {
        checkPassphrase(passphrase)
        val envelope = plan.secretsEnvelope ?: throw BackupError.Invalid("This snapshot has no encrypted sign-ins")
        return secretsBundle.summary(BackupCrypto.decrypt(envelope, passphrase, allowWeakIterations))
    }

    /** Applies the plan without updating the settings-sync ledger or stamps. */
    suspend fun applyRestore(plan: RestorePlan, passphrase: String? = null): RestoreResult {
        checkPassphrase(passphrase)
        // Authentication must happen before settings are changed.
        val secretBytes = if (passphrase != null && plan.secretsEnvelope != null) {
            BackupCrypto.decrypt(plan.secretsEnvelope, passphrase, allowWeakIterations)
        } else null
        val writes = linkedMapOf<String, JsonObject>()
        val removes = linkedSetOf<String>()
        val gateChanges = mutableListOf<Change.Apply>()
        for (change in plan.merge.applies) {
            if (change.key == SyncKeys.PIN_LOCK_GATES) gateChanges += change
            else if (change.to == null) removes += change.key else writes[change.key] = change.to
        }
        val applied = backup.applyEntriesAccepted(writes, removes)
        var blocked = false
        for (change in gateChanges) {
            val raw = change.to?.get("value") as? JsonArray ?: JsonArray(emptyList())
            val choices = raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (!gates.apply(syncableGates(choices))) blocked = true
        }
        val summary = secretBytes?.let { secretsBundle.restore(it) }
        return RestoreResult(applied.result.keysImported, summary, blocked)
    }

    private fun checkPassphrase(passphrase: String?) {
        if (passphrase != null && passphrase.length < 8) throw BackupError.Invalid("Passphrases need at least 8 characters")
    }
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
