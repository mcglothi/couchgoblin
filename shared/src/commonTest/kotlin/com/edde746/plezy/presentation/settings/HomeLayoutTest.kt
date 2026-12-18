package com.edde746.plezy.presentation.settings

import com.edde746.plezy.data.settings.HomeLayout
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class HomeLayoutTest {
    @Test fun eachSurfaceUsesItsOwnRange() = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true))
        val device = fixture.data.deviceSettings
        device.set(AppSettings.surfaceCardSizes, mapOf(
            "home.poster" to 500, "library.density" to 1, "grid.gap" to 120, "unknown" to 82,
        ))
        assertEquals(
            mapOf("home.poster" to 150, "library.density" to 50, "grid.gap" to 32),
            device.value(AppSettings.surfaceCardSizes),
        )
        fixture.checkFailures()
    }

    @Test fun applyPreservesConcurrentChangesAndRestoresImplicitSizes() = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true))
        val device = fixture.data.deviceSettings
        val other = mapOf("library.poster" to 125, "grid.gap" to 8, "library.density" to 175)
        device.set(AppSettings.surfaceCardSizes, other + ("home.landscape" to 95))
        device.set(AppSettings.homeShortcuts, true)
        val edited = HomeLayout(posters = 115, details = false, height = 125)
        device.applyHomeLayout(HomeLayout(), edited)
        assertEquals(other + mapOf("home.poster" to 115, "home.landscape" to 95), device.value(AppSettings.surfaceCardSizes))
        assertEquals(true, device.value(AppSettings.homeShortcuts))
        assertEquals(false, device.value(AppSettings.homeFocusInfo))
        assertEquals(125, device.value(AppSettings.homeFocusInfoSize))
        device.applyHomeLayout(edited, HomeLayout())
        assertEquals(other + ("home.landscape" to 95), device.value(AppSettings.surfaceCardSizes))
        assertEquals(true, device.value(AppSettings.homeFocusInfo))
        fixture.checkFailures()
    }
}
