package com.edde746.plezy.presentation.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class SidebarPinOrderTest {
    @Test fun movesOnePlaceAndStopsAtBothEdges() {
        assertEquals(listOf("b", "a", "c"), moveSidebarPin(listOf("a", "b", "c"), "b", -1))
        assertEquals(listOf("a", "c", "b"), moveSidebarPin(listOf("a", "b", "c"), "b", 1))
        assertEquals(listOf("a", "b"), moveSidebarPin(listOf("a", "b"), "a", -1))
        assertEquals(listOf("a", "b"), moveSidebarPin(listOf("a", "b"), "b", 1))
    }

    @Test fun ignoresStaleMoveKeyAndKeepsStaleSavedKeysWhenOrdering() {
        val saved = listOf("offline", "movies", "shows")
        assertEquals(saved, moveSidebarPin(saved, "gone", 1))
        assertEquals(listOf("shows", "offline", "movies"), reorderSidebarPins(saved, listOf("shows", "missing")))
    }
}
