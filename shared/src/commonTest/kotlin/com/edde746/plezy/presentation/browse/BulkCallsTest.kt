package com.edde746.plezy.presentation.browse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class BulkCallsTest {
    @Test fun workerPoolBoundsInFlightCallsAndPreservesOrder() = runTest {
        var running = 0
        var peak = 0
        val result = (0 until 17).toList().mapBulk {
            running++
            peak = maxOf(peak, running)
            delay((17 - it).toLong())
            running--
            it * 2
        }
        assertEquals(4, peak)
        assertEquals(0, running)
        assertEquals((0 until 17).map { it * 2 }, result)
        assertTrue(emptyList<Int>().mapBulk { it }.isEmpty())
    }

    @Test fun cancellationEscapesThePool() = runTest {
        assertFailsWith<CancellationException> {
            listOf(1, 2).mapBulk { throw CancellationException("leaving screen") }
        }
    }
}
