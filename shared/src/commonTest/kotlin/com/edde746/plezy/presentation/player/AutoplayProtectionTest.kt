package com.edde746.plezy.presentation.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoplayProtectionTest {
    @Test
    fun asksAfterTheConfiguredAutomaticTransitionsAndResetsOnInput() {
        val protection = AutoplayProtection()
        repeat(3) { assertFalse(protection.shouldAsk(3, series = true)) }
        assertTrue(protection.shouldAsk(3, series = true))
        protection.reset()
        repeat(3) { assertFalse(protection.shouldAsk(3, series = true)) }
        assertTrue(protection.shouldAsk(3, series = true))
    }

    @Test
    fun playlistAndDisabledTransitionsDoNotCount() {
        val protection = AutoplayProtection()
        repeat(10) {
            assertFalse(protection.shouldAsk(2, series = false))
            assertFalse(protection.shouldAsk(0, series = true))
        }
        repeat(2) { assertFalse(protection.shouldAsk(2, series = true)) }
        assertTrue(protection.shouldAsk(2, series = true))
    }

    @Test
    fun `retrying the same episode does not count again`() {
        val protection = AutoplayProtection()
        assertFalse(protection.shouldAsk(2, series = true, key = "a"))
        assertFalse(protection.shouldAsk(2, series = true, key = "a"))
        assertFalse(protection.shouldAsk(2, series = true, key = "a"))
        assertFalse(protection.shouldAsk(2, series = true, key = "b"))
        assertTrue(protection.shouldAsk(2, series = true, key = "c"))
    }
}
