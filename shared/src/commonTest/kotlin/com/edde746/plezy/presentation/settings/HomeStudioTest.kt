package com.edde746.plezy.presentation.settings

import com.edde746.plezy.data.settings.HomeDesign
import com.edde746.plezy.data.settings.HomeLayout
import com.edde746.plezy.data.settings.HomeRows
import com.edde746.plezy.data.settings.HomeStudio
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HomeStudioTest {
    @Test fun newRowsAppendAndOfflineRowsReturnToTheirPlace() {
        val rows = HomeRows(listOf("b", "offline", "a", "b"), listOf("b"))
        assertEquals(listOf("b", "a", "new"), rows.ordered(listOf("a", "b", "new")))
        assertEquals(listOf("offline", "a", "new"), rows.visible(listOf("new", "a", "offline", "b")) { it })
        assertEquals(listOf("a", "offline", "b", "new"), rows.move(listOf("b", "a", "new"), 0, 1).order)
        assertEquals(emptyList(), rows.visible(listOf("b")) { it })
    }

    @Test fun designsRoundTripAndChangingLayoutDoesNotRewriteThem() = runTest {
        val fixture = settingsFixture(SettingsPlatform(os = "Android", isTv = true))
        val device = fixture.data.deviceSettings
        val rows = HomeRows(listOf("c", "b", "a"), listOf("a"))
        val layout = HomeLayout.cinema.copy(rows = rows)
        val designs = listOf(HomeDesign("Movie night", layout), HomeDesign("Kids", HomeLayout.compact))
        device.applyHomeLayout(HomeLayout(), layout, designs)
        assertEquals(HomeStudio(rows, designs), device.value(AppSettings.homeStudio))
        device.applyHomeLayout(layout, HomeLayout.compact)
        assertEquals(HomeStudio(HomeRows(), designs), device.value(AppSettings.homeStudio))
        assertFailsWith<IllegalStateException> {
            device.applyHomeLayout(HomeLayout.compact, layout, emptyList(), expectedDesigns = emptyList())
        }
        assertEquals(false, device.value(AppSettings.homeFocusInfo))
        assertFailsWith<IllegalArgumentException> {
            device.applyHomeLayout(HomeLayout.compact, layout, designs + HomeDesign("kids", layout))
        }
        device.applyHomeLayout(HomeLayout.compact, layout, emptyList(), expectedDesigns = designs)
        assertEquals(HomeStudio(rows), device.value(AppSettings.homeStudio))
        fixture.checkFailures()
    }
}
