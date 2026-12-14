package com.edde746.plezy.ui.search

import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.ServerId
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.presentation.search.SearchFilter
import com.edde746.plezy.presentation.search.SearchPhase
import com.edde746.plezy.presentation.search.SearchResultGroup
import com.edde746.plezy.presentation.search.SearchResultUi
import com.edde746.plezy.presentation.search.SearchUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TvSearchFocusTest {
    @Test
    fun `keyboard right targets recent search`() {
        val state = SearchUiState("", SearchPhase.IDLE, emptyList(), SearchFilter.All, emptyList(), false, recentSearches = listOf("Dune"))
        assertEquals("recent/Dune", tvSearchFocusTarget(state))
    }

    @Test
    fun `keyboard right has no target without results`() {
        val state = SearchUiState("", SearchPhase.IDLE, emptyList(), SearchFilter.All, emptyList(), false)
        assertNull(tvSearchFocusTarget(state))
    }

    @Test
    fun `keyboard right ignores recent outside idle`() {
        val state = SearchUiState("", SearchPhase.EMPTY, emptyList(), SearchFilter.All, emptyList(), false, recentSearches = listOf("Dune"))
        assertNull(tvSearchFocusTarget(state))
    }

    @Test
    fun `up and down hand off with results`() {
        val person = SearchResultUi.Person(
            key = "person",
            name = "Jean Luc",
            credit = null,
            image = null,
            source = null,
            backend = BackendKind.JELLYFIN,
            route = Route.Person(ServerId("a"), "person", "Jean Luc"),
        )
        val state = SearchUiState("jean", SearchPhase.RESULTS, emptyList(), SearchFilter.All, listOf(SearchResultGroup(null, listOf(person))), false)
        assertEquals("result/person", tvSearchUpTarget(state))
        assertTrue(tvSearchDownReturnsToKeyboard(state))
    }

    @Test
    fun `dismissal falls back to the search field without results`() {
        val state = SearchUiState("", SearchPhase.IDLE, emptyList(), SearchFilter.All, emptyList(), false)
        assertEquals("field", tvSearchUpTarget(state))
    }

    @Test
    fun `up targets failure action`() {
        val state = SearchUiState("jean", SearchPhase.FAILED, emptyList(), SearchFilter.All, emptyList(), false)
        assertEquals("failed/action", tvSearchUpTarget(state))
    }
}
