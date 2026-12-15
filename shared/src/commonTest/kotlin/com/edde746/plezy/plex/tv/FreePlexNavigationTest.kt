package com.edde746.plezy.plex.tv

import com.edde746.plezy.catalog.CatalogItem
import com.edde746.plezy.catalog.CatalogItemIds
import com.edde746.plezy.catalog.CatalogSourceId
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.presentation.navigation.NavigationTabs
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.navigation.SidebarLayout
import com.edde746.plezy.presentation.navigation.TopLevelDestination
import com.edde746.plezy.settings.AppSettings
import kotlin.test.*

// Fork: the free destination follows Plex account availability, sidebar persistence and ordinary TV navigation.
class FreePlexNavigationTest {
    @Test fun destinationRequiresPlexAndRetainsOwnershipThroughChildScreens() {
        assertFalse(TopLevelDestination.FREE_PLEX in NavigationTabs.visible(false, false, false, false))
        assertTrue(TopLevelDestination.FREE_PLEX in NavigationTabs.visible(false, false, false, false, hasFreePlex = true))
        assertFalse(TopLevelDestination.FREE_PLEX in NavigationTabs.visible(true, false, false, false, hasFreePlex = true))
        val item = CatalogItem(CatalogSourceId.PLEX, MediaKind.MOVIE, "Free Movie", CatalogItemIds(plex = "vod:fixture"))
        for (route in listOf(Route.FreePlex, Route.CatalogDetail(item), Route.ExploreRow("hub", "Featured", freePlex = true), Route.CatalogSearch(CatalogSourceId.PLEX, freePlex = true))) {
            assertEquals(TopLevelDestination.FREE_PLEX, TopLevelDestination.owner(route))
        }
        assertEquals(TopLevelDestination.EXPLORE, TopLevelDestination.owner(Route.CatalogDetail(item.copy(ids = CatalogItemIds(plex = "fixture")))))
    }

    @Test fun defaultHomeSettingIsRegisteredAndSidebarMigrationKeepsUserChoices() {
        assertTrue(AppSettings.homeFreePlex.default)
        assertTrue(AppSettings.homeFreePlex in AppSettings.all)
        val defaults = SidebarLayout.legacy(emptyList(), emptyList(), true, false, false)
        val saved = defaults.filterNot { it.id == SidebarLayout.FREE_PLEX }.map { if (it.id == SidebarLayout.EXPLORE) it.copy(visible = false) else it }
        val merged = SidebarLayout.merge(saved, defaults)
        assertTrue(merged.single { it.id == SidebarLayout.FREE_PLEX }.visible)
        assertFalse(merged.single { it.id == SidebarLayout.EXPLORE }.visible)
        assertEquals(saved, merged.filterNot { it.id == SidebarLayout.FREE_PLEX })
    }
}
