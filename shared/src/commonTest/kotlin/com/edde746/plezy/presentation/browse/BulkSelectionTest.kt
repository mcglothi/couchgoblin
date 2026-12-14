package com.edde746.plezy.presentation.browse

import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import kotlin.test.*

class BulkSelectionTest {
    private fun item(id: String, server: String = "one") = MediaItem(id, BackendKind.PLEX, MediaKind.MOVIE, serverId = server)

    @Test fun togglingUsesServerIdentityAndKeepsModeWhenEmpty() {
        val one = item("1")
        val two = item("1", "two")
        var selection = BulkSelection().toggle(one).toggle(two)
        assertEquals(2, selection.items.size)
        selection = selection.toggle(one).toggle(two)
        assertTrue(selection.active)
        assertTrue(selection.items.isEmpty())
        assertFalse(BulkSelection().active)
    }

    @Test fun selectLoadedUnionsSnapshotsWithoutSelectingUnloadedSlots() {
        val evicted = item("old")
        val loaded = listOf(item("1"), item("2"), item("1"))
        val selection = BulkSelection().toggle(evicted).selectLoaded(loaded)
        assertEquals(setOf(evicted.globalKey, loaded[0].globalKey, loaded[1].globalKey), selection.items.keys)
        assertEquals(3, selection.items.size)
    }

}
