package com.edde746.plezy.log

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RotatingFileLogTest {
    private fun tempDir(): File = Files.createTempDirectory("cg-log-test-").toFile()

    @Test
    fun rotatesAcrossTwoFilesAndDropsOldestEntries() {
        val dir = tempDir()
        val log = RotatingFileLog(dir, maxFileBytes = 512L)
        try {
            for (i in 1..40) {
                log.append(1_700_000_000_000L + i, Log.Level.INFO, "Probe", "entry-$i " + "x".repeat(60), null)
            }
            val files = dir.listFiles()?.map { it.name }?.sorted().orEmpty()
            assertEquals(listOf(RotatingFileLog.ACTIVE_FILE_NAME, RotatingFileLog.PREVIOUS_FILE_NAME), files)
            assertTrue(log.activeFile.length() <= 512L)
            assertTrue(log.previousFile.length() <= 512L)

            val entries = log.readEntries()
            assertTrue(entries.isNotEmpty())
            assertFalse(entries.any { it.message.startsWith("entry-1 ") }, "oldest entries before rotation must be dropped")
            assertTrue(entries.last().message.startsWith("entry-40 "), "newest entry must be preserved")
            // Chronological oldest-first order across app.log.1 -> app.log
            for (i in 1 until entries.size) {
                assertTrue(entries[i].epochMillis > entries[i - 1].epochMillis)
            }
        } finally {
            log.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun preservesMultilineMessagesAndErrors() {
        val dir = tempDir()
        val log = RotatingFileLog(dir, maxFileBytes = 64 * 1024L)
        try {
            log.append(1000L, Log.Level.WARN, "Player", "line one\nline two", "java.lang.IllegalStateException: boom\n  at Foo.bar(Foo.kt:9)")
            log.append(2000L, Log.Level.INFO, "Net", "simple message", null)

            val entries = log.readEntries()
            assertEquals(2, entries.size)
            assertEquals("line one\nline two", entries[0].message)
            assertEquals("java.lang.IllegalStateException: boom\n  at Foo.bar(Foo.kt:9)", entries[0].error)
            assertEquals("simple message", entries[1].message)
            assertEquals(null, entries[1].error)
        } finally {
            log.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun uncaughtExceptionHandlerAppendsRedactedTraceAndCensusThenDelegates() {
        val dir = tempDir()
        val log = RotatingFileLog(dir, maxFileBytes = 64 * 1024L)
        val secret = "super-secret-token-99887766"
        LogRedaction.registerToken(secret)
        try {
            var delegatedThread: Thread? = null
            var delegatedError: Throwable? = null
            val handler = createUncaughtExceptionHandler(log) { t, e ->
                delegatedThread = t
                delegatedError = e
            }
            val fakeThread = Thread("DefaultDispatcher-worker-7")
            val failure = OutOfMemoryError("pthread_create (1040KB stack) failed: Try again token=$secret")

            handler.uncaughtException(fakeThread, failure)

            assertEquals(fakeThread, delegatedThread)
            assertEquals(failure, delegatedError)

            val rawDisk = log.activeFile.readText()
            assertFalse(rawDisk.contains(secret), "secret must never be written to disk")

            val crashes = log.readCrashRecords(limit = 5)
            assertEquals(1, crashes.size)
            val record = crashes.single()
            assertEquals("DefaultDispatcher-worker-7", record.thread)
            assertTrue(record.message.contains("OutOfMemoryError"))
            assertTrue(record.message.contains("pthread_create"))
            assertTrue(record.stackTrace.contains("OutOfMemoryError"))
            val census = assertNotNull(record.threadCensus)
            assertTrue(census.total > 0)
            assertTrue(census.groups.isNotEmpty())
        } finally {
            LogRedaction.clear()
            log.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun readCrashRecordsReturnsNewestFirstWithStructuredCensus() {
        val dir = tempDir()
        val log = RotatingFileLog(dir, maxFileBytes = 64 * 1024L)
        try {
            val firstCensus = ThreadCensus(total = 42, groups = listOf(ThreadGroupCount("OkHttp", 20), ThreadGroupCount("main", 1)))
            val secondCensus = ThreadCensus(total = 512, groups = listOf(ThreadGroupCount("DefaultDispatcher-worker", 380), ThreadGroupCount("Binder:123", 12)))

            log.appendUncaughtCrash(Thread("worker-1"), RuntimeException("first crash"), epochMillis = 1000L, census = firstCensus)
            log.append(1500L, Log.Level.INFO, "app", "normal line between crashes", null)
            log.appendUncaughtCrash(Thread("worker-2"), OutOfMemoryError("pthread_create failed"), epochMillis = 2000L, census = secondCensus)

            val crashes = log.readCrashRecords(limit = 10)
            assertEquals(2, crashes.size)
            assertEquals(2000L, crashes[0].timestamp)
            assertEquals("worker-2", crashes[0].thread)
            assertEquals(secondCensus, crashes[0].threadCensus)
            assertEquals(1000L, crashes[1].timestamp)
            assertEquals("worker-1", crashes[1].thread)
            assertEquals(firstCensus, crashes[1].threadCensus)
        } finally {
            log.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun uncaughtExceptionHandlerDelegatesEvenWhenDiskWriteFails() {
        // Passing a regular file as the directory makes mkdirs/FileOutputStream fail safely.
        val blocker = Files.createTempFile("cg-log-blocker-", ".tmp").toFile()
        val log = RotatingFileLog(blocker, maxFileBytes = 1024L)
        try {
            var delegated = false
            val handler = createUncaughtExceptionHandler(log) { _, _ -> delegated = true }
            handler.uncaughtException(Thread.currentThread(), IllegalStateException("boom"))
            assertTrue(delegated)
        } finally {
            log.close()
            blocker.delete()
        }
    }
}
