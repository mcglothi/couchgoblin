@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.edde746.plezy.settings.backup

import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BackupSchedulerTest {
    // The scheduler runs on its own virtual clock: the test's real waits for the database must not advance it.
    private val clockwork = kotlinx.coroutines.test.TestCoroutineScheduler()
    private val schedulerScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher(clockwork))

    @Test fun offNeverRunsAndDailyOnlyRunsWhenStale() = runTest {
        val fixture = BackupTestData()
        try {
            var runs = 0
            fixture.data.deviceSettings.set(AppSettings.backupSchedule, "off")
            BackupScheduler(fixture.data.deviceSettings, fixture.data.settingsBackup, { runs++ }, fixture.clock, schedulerScope).start()
            settle(); assertEquals(0, runs)

            fixture.data.deviceSettings.set(AppSettings.backupSchedule, "daily")
            // A real backup records itself; then the hourly check finds it fresh.
            val record: suspend () -> Unit = {
                runs++
                fixture.data.deviceSettings.set(AppSettings.backupLast, kotlinx.serialization.json.buildJsonObject {
                    put("at", kotlinx.serialization.json.JsonPrimitive(fixture.clock.now().toString()))
                })
            }
            val daily = BackupScheduler(fixture.data.deviceSettings, fixture.data.settingsBackup, record, fixture.clock, schedulerScope)
            daily.start(); settle(); assertEquals(1, runs)
            clockwork.advanceTimeBy(3_600_001); settle(); assertEquals(1, runs)
            daily.stop()
        } finally { fixture.close() }
    }

    @Test fun changeDebouncesAllowedRowsAndStopCancelsPendingWork() = runTest {
        val fixture = BackupTestData()
        try {
            var runs = 0
            fixture.data.deviceSettings.set(AppSettings.backupSchedule, "change")
            val scheduler = BackupScheduler(fixture.data.deviceSettings, fixture.data.settingsBackup, { runs++ }, fixture.clock, schedulerScope)
            scheduler.start(); settle()
            fixture.data.deviceSettings.set(AppSettings.enableHdr, false)
            fixture.data.deviceSettings.set(AppSettings.enableHdr, true)
            settle()
            clockwork.advanceTimeBy(119_000); settle(); assertEquals(0, runs)
            clockwork.advanceTimeBy(1_001); settle(); assertEquals(1, runs)
            // Only Backup's own rows changing is not a settings change.
            fixture.data.deviceSettings.set(AppSettings.backupSchedule, "change")
            fixture.data.deviceSettings.set(AppSettings.backupAutoDestination, "device")
            settle(); clockwork.advanceTimeBy(130_000); settle(); assertEquals(1, runs)
            fixture.data.deviceSettings.set(AppSettings.enableHdr, false)
            settle()
            scheduler.stop()
            clockwork.advanceTimeBy(130_000); settle(); assertEquals(1, runs)
        } finally { fixture.close() }
    }

    /** The database answers on its own thread: let its reads and emissions land, then run what they woke. */
    private suspend fun settle() = repeat(15) {
        clockwork.runCurrent()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(10) }
    }
}
