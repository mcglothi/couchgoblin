package com.edde746.plezy.presentation.search

import com.edde746.plezy.catalog.CatalogItem

/** Fork: a genre chip from one of the active profile's visible libraries. */
data class SearchGenre(val title: String, val libraryKey: String, val filterValue: String)

/** Fork: empty-search suggestions, bounded for TV and independent of query results. */
data class SearchSuggestions(val genres: List<SearchGenre> = emptyList(), val trending: List<CatalogItem> = emptyList())
