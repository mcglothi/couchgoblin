package com.edde746.plezy.plex

import com.edde746.plezy.model.*
import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** Fork: native original-title search hits are retained; quick filters and ranked rows stay server-side. */
class SmartHomeTransportTest {
    @Test fun originalTitleSearchUsesNativeSearchAndKeepsTheLocalizedHit() = runTest {
        val requests = mutableListOf<Url>()
        val client = testPlexClient({ request ->
            requests += request.url
            assertEquals("/library/search", request.url.encodedPath)
            jsonResponse("""{"MediaContainer":{"SearchResult":[{"reason":"originalTitle","Metadata":{"ratingKey":"1","type":"movie","title":"Spirited Away","originalTitle":"千と千尋の神隠し","librarySectionID":1}}]}}""")
        })
        try {
            val found = client.searchItems("千と千尋")
            assertEquals("千と千尋", requests.single().parameters["query"])
            assertEquals("Spirited Away", found.single().title)
            assertEquals("千と千尋の神隠し", found.single().originalTitleSubtitle)
            assertEquals(found, rankMediaSearchResults(found, "千と千尋"))
        } finally { client.close() }
    }
    @Test fun rankedUnwatchedAndQualityQueriesSendNativeFiltersAndBoundedPaging() = runTest {
        val requests = mutableListOf<Url>()
        val client = testPlexClient({ request -> requests += request.url; jsonResponse("""{"MediaContainer":{"Metadata":[],"totalSize":0}}""") })
        try {
            client.fetchLibraryPagedContent("1", LibraryQuery(kind = MediaKind.MOVIE, limit = 20, sort = LibrarySort("audienceRating"),
                filters = listOf(LibraryFilter("unwatched", listOf("1")), LibraryFilter("resolution", listOf("4k")), LibraryFilter("hdr", listOf("1")))))
            val query = requests.single().parameters
            assertEquals("audienceRating:desc", query["sort"])
            assertEquals("1", query["unwatched"])
            assertEquals("4k", query["resolution"])
            assertEquals("1", query["hdr"])
            assertEquals("20", query["X-Plex-Container-Size"])
        } finally { client.close() }
    }
}
