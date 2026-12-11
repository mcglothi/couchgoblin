package com.edde746.plezy.settings.sync

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.export.SettingsBackup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Stamps when each portable setting last changed on this device, from the literal rows ([DeviceSettingsRepository.observeRaw]),
 * so a merge can tell which side wrote last. Stamps persist in [AppSettings.settingsSyncStamps], merged with what is already
 * there. A pull's own writes are not local changes: [pulling] holds the stamper while it writes and then expects exactly
 * the rows the write left, so their emissions (early, late or folded into the first snapshot) stamp nothing.
 */
class SettingsChangeStamper(
    private val settings: DeviceSettingsRepository,
    private val backup: SettingsBackup,
    private val clock: Clock = Clock.System,
) {
    private val mutex = Mutex()
    private var job: Job? = null
    private var prior: Map<String, String>? = null

    /** Rows a pull wrote: key to the stored JSON it left, null for a removed row. */
    private val expected = mutableMapOf<String, String?>()
    private val stamps = mutableMapOf<String, Instant>()

    /**
     * Runs a pull's [write] with stamping held, then expects the rows of [keys] as they now are. [keys] is computed from
     * the write's result.
     */
    suspend fun <T> pulling(write: suspend () -> T, keys: (T) -> Set<String>): T = mutex.withLock {
        val result = write()
        val written = keys(result)
        if (written.isNotEmpty()) {
            val now = settings.readRaw()
            for (key in written) {
                val value = now[key]
                // Already in the last snapshot: no emission will show it as a change.
                if (prior != null && prior?.get(key) == value) expected.remove(key) else expected[key] = value
            }
        }
        result
    }

    /** Records [modifiedAt] for a key changed by a successfully applied pull. */
    suspend fun record(key: String, modifiedAt: Instant) = mutex.withLock { stamps[key] = modifiedAt }

    /** Starts observing device-setting rows in [scope]. */
    fun start(scope: CoroutineScope) {
        if (job == null) {
            job = scope.launch {
                settings.observeRaw().collect { rows -> mutex.withLock { stamp(rows) } }
            }
        }
    }

    /** Stops observing device-setting rows. */
    fun stop() {
        job?.cancel()
        job = null
        prior = null
    }

    /** Forgets this run's stamps and expectations (Sync turned off). */
    suspend fun clear() = mutex.withLock {
        stamps.clear()
        expected.clear()
    }

    /** Combines persisted timestamps with timestamps collected in this process. */
    suspend fun merged(persisted: Map<String, Instant>): Map<String, Instant> = mutex.withLock { persisted + stamps }

    /** Returns a snapshot of timestamps collected in this process. */
    suspend fun snapshot(): Map<String, Instant> = mutex.withLock { stamps.toMap() }

    private suspend fun stamp(rows: Map<String, String>) {
        val old = prior
        prior = rows
        if (old != null) {
            var changed = false
            for (key in old.keys + rows.keys) {
                if (old[key] == rows[key]) continue
                // The PIN Lock gate choices live in their own row and travel as one sync key.
                val syncKey = if (key == GATES_ROW) SyncKeys.PIN_LOCK_GATES else key.takeIf(backup::isPortable) ?: continue
                // A pull's write, or an emission from before it landed: not a local change.
                if (key in expected) continue
                stamps[syncKey] = clock.now()
                changed = true
            }
            if (changed) persist()
        }
        // Expectations end once the rows show the pulled value.
        expected.entries.removeAll { (key, value) -> rows[key] == value }
    }

    /** Writes this run's stamps over the persisted ones, keeping those of keys not changed since the app started. */
    private suspend fun persist() {
        val persisted = settings.value(AppSettings.settingsSyncStamps).orEmpty().mapNotNull { (key, value) ->
            val at = (value as? JsonPrimitive)?.contentOrNull?.let { runCatching { Instant.parse(it) }.getOrNull() }
            at?.let { key to it }
        }.toMap()
        val all = persisted + stamps
        settings.set(AppSettings.settingsSyncStamps, JsonObject(all.mapValues { JsonPrimitive(it.value.toString()) }))
    }

    companion object {
        /** The row of the PIN Lock gate choices ([AppSettings.libraryLockGates]). */
        val GATES_ROW: String = AppSettings.libraryLockGates.key
    }
}
