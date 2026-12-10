package com.edde746.plezy.settings.sync

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class SyncMergeTest {
    private val before = Instant.parse("2026-01-01T00:00:00Z")
    private val after = Instant.parse("2026-01-02T00:00:00Z")
    private fun value(value: Boolean) = buildJsonObject { put("type", "bool"); put("value", JsonPrimitive(value)) }

    @Test fun `remote only change applies`() {
        val plan = SyncMerge.merge(Ledger(mapOf("x" to RemoteEntry(value(false), before))), mapOf("x" to LocalEntry(value(false), before)), RemoteDoc(after, "tv", mapOf("x" to RemoteEntry(value(true), after))), after)
        assertEquals(1, plan.applies.size); assertTrue(plan.pushes.isEmpty())
    }

    @Test fun `local only change pushes`() {
        val plan = SyncMerge.merge(Ledger(mapOf("x" to RemoteEntry(value(false), before))), mapOf("x" to LocalEntry(value(true), after)), null, after)
        assertEquals(1, plan.pushes.size); assertTrue(plan.applies.isEmpty())
    }

    @Test fun `same concurrent edit is a no op`() {
        val plan = SyncMerge.merge(Ledger(mapOf("x" to RemoteEntry(value(false), before))), mapOf("x" to LocalEntry(value(true), after)), RemoteDoc(after, "tv", mapOf("x" to RemoteEntry(value(true), after))), after)
        assertTrue(plan.applies.isEmpty()); assertTrue(plan.pushes.isEmpty()); assertTrue(plan.conflicts.isEmpty())
    }

    @Test fun `later edit wins and records conflict`() {
        val plan = SyncMerge.merge(Ledger(mapOf("x" to RemoteEntry(value(false), before))), mapOf("x" to LocalEntry(value(true), after)), RemoteDoc(before, "tv", mapOf("x" to RemoteEntry(null, before))), after)
        assertEquals("local", plan.conflicts.single().winner); assertEquals(1, plan.pushes.size)
    }

    @Test fun `push keeps old base for a remote change not applied locally`() {
        val base = Ledger(mapOf("x" to RemoteEntry(value(false), before)))
        val plan = SyncMerge.merge(
            base,
            mapOf("x" to LocalEntry(value(false), before), "y" to LocalEntry(value(true), after)),
            RemoteDoc(after, "tv", mapOf("x" to RemoteEntry(value(true), after))),
            after,
        )
        assertEquals(value(false), ledgerAfterPush(plan, base).entries["x"]!!.value)
        assertEquals(value(true), ledgerAfterPush(plan, base).entries["y"]!!.value)
    }

    @Test fun `push does not acknowledge a newly introduced remote key`() {
        val plan = SyncMerge.merge(
            Ledger(),
            mapOf("y" to LocalEntry(value(true), after)),
            RemoteDoc(after, "tv", mapOf("x" to RemoteEntry(value(true), after))),
            after,
        )
        assertTrue("x" !in ledgerAfterPush(plan, Ledger()).entries)
    }

    @Test fun `pull retains remote base for local work still to push`() {
        val base = Ledger(mapOf("x" to RemoteEntry(value(false), before)))
        val remote = RemoteDoc(after, "tv", mapOf("x" to RemoteEntry(value(false), before)))
        val plan = SyncMerge.merge(base, mapOf("x" to LocalEntry(value(true), after)), remote, after)
        assertEquals(value(false), ledgerAfterPull(plan, base, remote, emptySet(), emptySet()).entries["x"]!!.value)
    }

    @Test fun `a device joining keeps an existing tombstones time`() {
        val plan = SyncMerge.merge(Ledger(), emptyMap(), RemoteDoc(before, "tv", mapOf("x" to RemoteEntry(null, before))), after)
        assertEquals(RemoteEntry(null, before), plan.merged.prefs["x"])
        assertTrue(plan.applies.isEmpty()); assertTrue(plan.pushes.isEmpty())
    }
}
