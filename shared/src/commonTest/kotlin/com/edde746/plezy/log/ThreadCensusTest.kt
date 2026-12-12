package com.edde746.plezy.log

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class ThreadCensusTest {
    @Test
    fun normalizeStripsTrailingDigitsAndSeparators() {
        assertEquals("DefaultDispatcher-worker", ThreadDiagnostics.normalizeThreadName("DefaultDispatcher-worker-1"))
        assertEquals("DefaultDispatcher-worker", ThreadDiagnostics.normalizeThreadName("DefaultDispatcher-worker-42"))
        assertEquals("Binder:1234", ThreadDiagnostics.normalizeThreadName("Binder:1234_3"))
        assertEquals("AsyncTask", ThreadDiagnostics.normalizeThreadName("AsyncTask #7"))
        assertEquals("Thread", ThreadDiagnostics.normalizeThreadName("Thread-19"))
        assertEquals("pool-2-thread", ThreadDiagnostics.normalizeThreadName("pool-2-thread-11"))
        assertEquals("main", ThreadDiagnostics.normalizeThreadName("main"))
        assertEquals("(unnamed)", ThreadDiagnostics.normalizeThreadName(""))
        assertEquals("(unnamed)", ThreadDiagnostics.normalizeThreadName("   "))
        assertEquals("(unnamed)", ThreadDiagnostics.normalizeThreadName(null))
        assertEquals("12345", ThreadDiagnostics.normalizeThreadName("12345"))
    }

    @Test
    fun groupingCountsSortsByFrequencyThenNameAndCapsAtLimit() {
        val names = buildList {
            repeat(5) { add("DefaultDispatcher-worker-${it + 1}") }
            repeat(3) { add("OkHttp-${it + 1}") }
            repeat(3) { add("Binder:99_${it + 1}") }
            for (i in 1..20) add("UniqueGroup-$i-1")
        }

        val census = ThreadDiagnostics.groupThreadNames(names, limit = 15, redact = false)

        assertEquals(31, census.total)
        assertEquals(15, census.groups.size)
        assertEquals(ThreadGroupCount("DefaultDispatcher-worker", 5), census.groups[0])
        assertEquals(ThreadGroupCount("Binder:99", 3), census.groups[1])
        assertEquals(ThreadGroupCount("OkHttp", 3), census.groups[2])
    }

    @Test
    fun groupingRedactsRegisteredSecretsInThreadNames() {
        val secretHost = "secret-media-box.example.com"
        LogRedaction.registerServerUrl("https://$secretHost:32400")
        try {
            val census = ThreadDiagnostics.groupThreadNames(
                listOf("OkHttp https://$secretHost:32400/stream/1", "OkHttp https://$secretHost:32400/stream/2"),
                limit = 15,
            )
            assertEquals(2, census.total)
            assertEquals(1, census.groups.size)
            assertFalse(census.groups.single().name.contains(secretHost))
        } finally {
            LogRedaction.clear()
        }
    }

    @Test
    fun formatOneLineIncludesTotalAndTopFiveGroups() {
        val census = ThreadCensus(
            total = 99,
            groups = (1..8).map { ThreadGroupCount("pool-$it", 20 - it) },
        )
        val line = ThreadDiagnostics.formatOneLine(census, topN = 5)
        assertTrue(line.startsWith("threads total=99 top=["))
        assertTrue(line.contains("pool-1=19"))
        assertTrue(line.contains("pool-5=15"))
        assertFalse(line.contains("pool-6="))
    }

    @Test
    fun threadSamplerLogsEveryFiveMinutesOnlyWhilePlaying() = runTest {
        val playing = MutableStateFlow(false)
        val logged = mutableListOf<String>()
        var calls = 0
        val sampler = ThreadSampler(
            playing = playing,
            period = 5.minutes,
            capture = {
                calls++
                ThreadCensus(total = 10 + calls, groups = listOf(ThreadGroupCount("worker", 4)))
            },
            log = { logged += it },
        )
        val job = launch { sampler.run() }
        try {
            runCurrent()
            advanceTimeBy(30.minutes)
            assertEquals(0, logged.size)

            playing.value = true
            runCurrent()
            advanceTimeBy(4.minutes)
            runCurrent()
            assertEquals(0, logged.size)
            advanceTimeBy(1.minutes)
            runCurrent()
            assertEquals(1, logged.size)
            assertTrue(logged[0].contains("threads total=11"))

            advanceTimeBy(5.minutes)
            runCurrent()
            assertEquals(2, logged.size)
            assertTrue(logged[1].contains("threads total=12"))

            playing.value = false
            runCurrent()
            advanceTimeBy(20.minutes)
            runCurrent()
            assertEquals(2, logged.size)
        } finally {
            job.cancel()
        }
    }
}
