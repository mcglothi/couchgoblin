package com.edde746.plezy.settings.sync

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.export.SettingsBackup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock
import kotlin.time.Instant

/** Watches literal database rows and timestamps user changes; expected pull writes are consumed without stamping. */
class SettingsChangeStamper(
    private val settings: DeviceSettingsRepository,
    private val backup: SettingsBackup,
    private val clock: Clock = Clock.System,
) {
    private var job: Job? = null
    private var prior: Map<String, String>? = null
    private val expected = mutableMapOf<String, String?>()
    private val stamps = mutableMapOf<String, Instant>()

    /** Marks [keys] as writes expected from a pending pull. */
    fun expectKeys(keys: Set<String>) {
        keys.forEach { expected[it] = null }
    }

    /** Clears pending pull-write expectations. */
    fun clearExpectations() {
        expected.clear()
    }

    /** Keeps expectations only for [keys] accepted by the import path. */
    fun retainExpectations(keys: Set<String>) {
        expected.keys.retainAll(keys)
    }

    /** Records [modifiedAt] for a key changed by a successfully applied pull. */
    fun record(key: String, modifiedAt: Instant) {
        stamps[key] = modifiedAt
    }

    /** Starts observing device-setting rows in [scope]. */
    fun start(scope: CoroutineScope) {
        if (job == null) {
            job = scope.launch {
                settings.observeRaw().collect { rows -> stamp(rows) }
            }
        }
    }

    /** Stops observing device-setting rows. */
    fun stop() {
        job?.cancel()
        job = null
        prior = null
    }

    /** Combines persisted timestamps with timestamps collected in this process. */
    fun merged(persisted: Map<String, Instant>): Map<String, Instant> = persisted + stamps

    /** Returns a snapshot of timestamps collected in this process. */
    fun snapshot(): Map<String, Instant> = stamps.toMap()

    private suspend fun stamp(rows: Map<String, String>) {
        val old = prior
        prior = rows
        if (old == null) return

        var changed = false
        (old.keys + rows.keys)
            .filter { old[it] != rows[it] && backup.isPortable(it) }
            .forEach { key ->
                val expectedWrite = key in expected
                expected.remove(key)
                if (!expectedWrite) {
                    stamps[key] = clock.now()
                    changed = true
                }
            }

        if (changed) {
            settings.set(
                AppSettings.settingsSyncStamps,
                JsonObject(stamps.mapValues { JsonPrimitive(it.value.toString()) }),
            )
        }
    }
}
