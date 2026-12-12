package com.edde746.plezy.log

import kotlin.concurrent.Volatile

/** One uncaught-exception crash record persisted in the on-disk log. */
data class CrashLogRecord(
    val timestamp: Long,
    val thread: String,
    val message: String,
    val stackTrace: String,
    val threadCensus: ThreadCensus? = null,
)

/** One OS-recorded process exit (e.g. Android 11+ `ApplicationExitInfo`). */
data class ExitInfoRecord(
    val reason: String,
    val status: Int,
    val importance: Int,
    val timestamp: Long,
    val description: String? = null,
    val pssKb: Long? = null,
    val rssKb: Long? = null,
)

/**
 * On-disk redacted log store (e.g. rotating files on Android) plus recent crash records read from it.
 */
interface PersistentLogStore {
    /** Appends an already-redacted log record. Must never throw. */
    fun append(epochMillis: Long, level: Log.Level, tag: String, message: String, error: String?)

    /** Reads persisted entries oldest-first. */
    fun readEntries(): List<LogBuffer.Entry>

    /** Reads persisted uncaught-exception crash records, newest first. */
    fun readCrashRecords(limit: Int = 10): List<CrashLogRecord>
}

/** Process-wide persistent log store installed by the platform (Android). */
object PersistentLog {
    @Volatile
    var store: PersistentLogStore? = null
}
