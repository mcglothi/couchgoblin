package com.edde746.plezy.ui.settings

import com.edde746.plezy.servers.LibraryLockConfig
import com.edde746.plezy.servers.LockGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PinLockGateRowStateTest {
    @Test
    fun allOfSettingsCoversEverySettingsSectionWithoutChangingItsStoredValue() {
        val config = LibraryLockConfig(
            gates = LockGate.entries.associateWith { gate ->
                when (gate) {
                    LockGate.SETTINGS -> true
                    LockGate.SETTINGS_PROFILES_AND_LOCK -> false
                    else -> !gate.section
                }
            },
        )

        LockGate.entries.filter { it.section }.forEach { gate ->
            val row = pinLockGateRowState(config, unlocked = true, gate)
            assertTrue(row.checked, "$gate is shown on while All of Settings is on")
            assertFalse(row.enabled, "$gate cannot be changed while covered")
        }
        assertTrue(pinLockGateRowState(config, unlocked = true, LockGate.SETTINGS_APPEARANCE).coveredByAllSettings)
        assertFalse(pinLockGateRowState(config, unlocked = true, LockGate.SETTINGS_PROFILES_AND_LOCK).coveredByAllSettings)
    }

    @Test
    fun sectionsReturnToTheirStoredStateWhenAllOfSettingsIsOff() {
        val config = LibraryLockConfig(
            gates = mapOf(
                LockGate.SETTINGS to false,
                LockGate.SETTINGS_APPEARANCE to true,
                LockGate.SETTINGS_PLAYBACK to false,
                LockGate.SETTINGS_CONNECTIONS to true,
                LockGate.SETTINGS_PROFILES_AND_LOCK to false,
            ),
        )

        listOf(
            LockGate.SETTINGS_APPEARANCE to true,
            LockGate.SETTINGS_PLAYBACK to false,
            LockGate.SETTINGS_CONNECTIONS to true,
        ).forEach { (gate, checked) ->
            val row = pinLockGateRowState(config, unlocked = true, gate)
            assertEquals(checked, row.checked, "$gate keeps its stored display value")
            assertTrue(row.enabled, "$gate can be changed when not covered")
            assertFalse(row.coveredByAllSettings)
        }

        val alwaysOn = pinLockGateRowState(config, unlocked = true, LockGate.SETTINGS_PROFILES_AND_LOCK)
        assertTrue(alwaysOn.checked)
        assertFalse(alwaysOn.enabled)
    }
}
