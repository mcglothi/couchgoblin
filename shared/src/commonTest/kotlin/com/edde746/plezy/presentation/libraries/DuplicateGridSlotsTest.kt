package com.edde746.plezy.presentation.libraries

import com.edde746.plezy.model.*
import kotlin.test.*

class DuplicateGridSlotsTest {
    private fun item(id: String, guid: String) = MediaItem(id, BackendKind.PLEX, MediaKind.MOVIE, guid = guid)
    @Test fun duplicatesAcrossPagesSurviveEvictionAndPreserveSourceOffsets() {
        val slots = DuplicateGridSlots()
        slots.observe(mapOf(0 to item("a", "imdb://tt1"), 1 to item("b", "imdb://tt1")), true)
        slots.observe(mapOf(200 to item("c", "imdb://tt1"), 201 to item("d", "imdb://tt2")), true)
        assertNull(slots.displayIndex(200))
        assertEquals(199, slots.displayIndex(201))
        assertEquals(201, slots.sourceIndex(199))
        assertEquals(298, slots.total(300))
        slots.clear()
        assertEquals(300, slots.total(300))
    }
    @Test fun disabledDoesNotRemoveSlots() {
        val slots = DuplicateGridSlots()
        slots.observe(mapOf(0 to item("a", "tmdb://2"), 1 to item("b", "tmdb://2")), false)
        assertEquals(2, slots.total(2))
        assertEquals(1, slots.sourceIndex(1))
    }
}
