package com.edde746.plezy.presentation.seerr

import com.edde746.plezy.catalog.*
import com.edde746.plezy.model.MediaKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.*
import kotlin.test.*

/** Fork: remote browsing cancels obsolete work and retries failed pages without losing loaded titles. */
class SeerrBrowseStoreTest {
    private fun item(id: Int) = CatalogItem(CatalogSourceId.SEERR, MediaKind.MOVIE, "Movie $id", CatalogItemIds(tmdb = id))

    @Test
    fun rapidFeedChangesDiscardTheOldFeed(): Unit = runTest {
        val old = CompletableDeferred<CatalogPage>()
        val first = SeerrBrowseChoice("trending", "Trending")
        val next = SeerrBrowseChoice("movies", "Movies")
        val store = SeerrBrowseStore(first, { choice, _ ->
            if (choice == first) old.await() else CatalogPage(listOf(item(2)))
        }, backgroundScope)
        store.more()
        runCurrent()
        store.select(next)
        runCurrent()
        old.complete(CatalogPage(listOf(item(1))))
        runCurrent()
        assertEquals(listOf(2), store.state.value.items.map { it.ids.tmdb })
        assertEquals(next, store.state.value.choice)
        store.close()
    }

    @Test
    fun retryKeepsThePageAndDeduplicatesOverlappingResults(): Unit = runTest {
        val pages = mutableListOf<Int>()
        var fail = true
        val store = SeerrBrowseStore(SeerrBrowseChoice("movies", "Movies"), { _, page ->
            pages += page
            if (page == 1) CatalogPage(listOf(item(1)), hasMore = true)
            else if (fail) error("temporarily unavailable") else CatalogPage(listOf(item(1), item(2)))
        }, backgroundScope)
        store.more()
        runCurrent()
        store.more()
        runCurrent()
        assertEquals(listOf(1), store.state.value.items.map { it.ids.tmdb })
        assertNotNull(store.state.value.error)
        fail = false
        store.more()
        runCurrent()
        assertEquals(listOf(1, 2, 2), pages)
        assertEquals(listOf(1, 2), store.state.value.items.map { it.ids.tmdb })
        assertFalse(store.state.value.hasMore)
        assertNull(store.state.value.error)
        store.close()
    }
}
