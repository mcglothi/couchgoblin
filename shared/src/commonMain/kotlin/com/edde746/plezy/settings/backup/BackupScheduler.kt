package com.edde746.plezy.settings.backup

import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.log.Log
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.settings.export.SettingsBackup
import com.edde746.plezy.settings.sync.SyncKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Fork: runs caller-supplied automatic backups. The caller must invoke [BackupService.backUp] without a passphrase:
 * automatic backups never include sign-ins.
 */
class BackupScheduler(
    private val settings: DeviceSettingsRepository,
    private val backup: SettingsBackup,
    private val run: suspend () -> Unit,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {
    private var job: Job? = null

    /** Starts the selected schedule. Calling it again first stops the prior observer. */
    fun start() {
        stop()
        job = scope.launch {
            when (settings.value(AppSettings.backupSchedule)) {
                "daily" -> daily()
                "change" -> changes()
            }
        }
    }

    /** Stops an active schedule. */
    fun stop() { job?.cancel(); job = null }

    private suspend fun daily() {
        while (true) {
            if (isStale()) safelyRun()
            delay(1.hours)
        }
    }

    private suspend fun changes() = kotlinx.coroutines.coroutineScope {
        var previous: Map<String, String>? = null
        var pending: Job? = null
        settings.observeRaw().collect { current ->
            val before = previous
            previous = current
            if (before == null) return@collect
            val changed = (before.keys + current.keys).filter { before[it] != current[it] }
            if (changed.none { SyncKeys.allowed(it, backup) }) return@collect
            pending?.cancel()
            // A child of this schedule's job, so stop() cancels a pending run too.
            pending = launch { delay(2.minutes); safelyRun() }
        }
    }

    private suspend fun isStale(): Boolean {
        val value = settings.value(AppSettings.backupLast) ?: return true
        val at = (value["at"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            ?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return true
        return clock.now() - at >= 24.hours
    }

    private suspend fun safelyRun() {
        try {
            run()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("backup", e) { "Automatic backup failed" }
        }
    }
}
