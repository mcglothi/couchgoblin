package com.edde746.plezy.presentation.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SidebarLayoutTest {
    @Test fun migratesLegacyPinsShortcutsAndVisibilityWithoutDroppingOfflineLibrary() {
        val legacy = SidebarLayout.legacy(
            libraryKeys = listOf("offline:1", "server:movies"), shortcutIds = listOf("CALENDAR"),
            showExplore = false, showDownloads = false, mediaManager = false,
        )
        assertEquals(listOf("library:offline:1", "library:server:movies"), legacy.filter { it.kind == SidebarLayoutKind.LIBRARY }.map { it.id })
        assertEquals(false, legacy.first { it.id == SidebarLayout.EXPLORE }.visible)
        assertEquals(false, legacy.first { it.id == SidebarLayout.DOWNLOADS }.visible)
        assertEquals(true, legacy.first { it.id == SidebarLayout.shortcutId(SidebarShortcut.CALENDAR) }.visible)
        assertEquals(false, legacy.first { it.id == SidebarLayout.shortcutId(SidebarShortcut.MEDIA_MANAGER) }.visible)
    }

    @Test fun mergeKeepsSavedUnavailableChoiceAndAddsNewLibraryVisible() {
        val saved = listOf(
            SidebarLayoutItem("library:offline:1", SidebarLayoutKind.LIBRARY, false),
            SidebarLayoutItem(SidebarLayout.SETTINGS, SidebarLayoutKind.DESTINATION, false),
        )
        val defaults = SidebarLayout.legacy(listOf("server:new"), emptyList(), true, true, true)
        val merged = SidebarLayout.merge(saved, defaults)
        assertEquals(false, merged.first { it.id == "library:offline:1" }.visible)
        assertEquals(true, merged.first { it.id == "library:server:new" }.visible)
        assertEquals(true, merged.first { it.id == SidebarLayout.SETTINGS }.visible)
    }

    @Test fun legacyEmptyPinsRetainsShowNewLibrariesByDefault() {
        val legacy = SidebarLayout.legacy(listOf("server:first", "server:later"), emptyList(), true, true, true)
        assertEquals(listOf("library:server:first", "library:server:later"), legacy.filter { it.kind == SidebarLayoutKind.LIBRARY && it.visible }.map { it.id })
        assertEquals(false, legacy.filter { it.kind == SidebarLayoutKind.SHORTCUT }.any { it.visible })
    }

    @Test fun guardrailsKeepSettingsAndOneContentDestination() {
        val allHidden = SidebarLayout.destinationIds.map { id -> SidebarLayoutItem(id, SidebarLayoutKind.DESTINATION, false) }
        assertEquals("Settings must remain visible", SidebarLayout.valid(allHidden))
        val noContent = allHidden.map { if (it.id == SidebarLayout.SETTINGS) it.copy(visible = true) else it }
        assertEquals("At least one content destination must remain visible", SidebarLayout.valid(noContent))
        assertNull(SidebarLayout.valid(noContent.map { if (it.id == SidebarLayout.HOME) it.copy(visible = true) else it }))
    }

    @Test fun tvMoveUsesTheUnifiedOrderAcrossDestinationsAndShortcuts() {
        val layout = SidebarLayout.legacy(emptyList(), listOf("CALENDAR"), true, true, true)
        val moved = SidebarLayout.move(layout, SidebarLayout.shortcutId(SidebarShortcut.CALENDAR), -20)
        assertEquals(SidebarLayout.shortcutId(SidebarShortcut.CALENDAR), moved.first().id)
    }

    @Test fun unifiedMoveRetainsHiddenAndUnavailableEntriesAndClampsAtEnds() {
        val layout = listOf(
            SidebarLayoutItem(SidebarLayout.HOME, SidebarLayoutKind.DESTINATION, true),
            SidebarLayoutItem("library:offline", SidebarLayoutKind.LIBRARY, false),
            SidebarLayoutItem("shortcut:CALENDAR", SidebarLayoutKind.SHORTCUT, true),
            SidebarLayoutItem(SidebarLayout.DOWNLOADS, SidebarLayoutKind.DESTINATION, false),
        )
        val moved = SidebarLayout.move(layout, "library:offline", 50)
        assertEquals(layout[1], moved.last())
        assertEquals(moved, SidebarLayout.move(moved, "library:offline", 1))
        assertEquals(layout, SidebarLayout.reorder(moved, layout.map { it.id }))
        assertEquals(layout, SidebarLayout.move(layout, "missing", -1))
    }

    @Test fun reorderingLibrariesKeepsDestinationsInPlaceAndOfflineEntries() {
        val layout = SidebarLayout.legacy(listOf("offline", "movies", "shows"), emptyList(), true, true, true)
        val reordered = SidebarLayout.reorderKind(
            layout,
            SidebarLayoutKind.LIBRARY,
            listOf(SidebarLayout.libraryId("shows"), SidebarLayout.libraryId("movies")),
        )
        assertEquals(
            listOf("shows", "movies", "offline"),
            reordered.filter { it.kind == SidebarLayoutKind.LIBRARY }.mapNotNull { SidebarLayout.libraryKey(it.id) },
        )
        assertEquals(
            layout.filter { it.kind == SidebarLayoutKind.DESTINATION }.map { it.id },
            reordered.filter { it.kind == SidebarLayoutKind.DESTINATION }.map { it.id },
        )
    }
}
