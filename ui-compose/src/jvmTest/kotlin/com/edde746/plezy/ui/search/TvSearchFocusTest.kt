package com.edde746.plezy.ui.search

import com.edde746.plezy.presentation.search.SearchFilter
import com.edde746.plezy.presentation.search.SearchPhase
import com.edde746.plezy.presentation.search.SearchUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
