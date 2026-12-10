package com.edde746.plezy.jellyfin

import com.edde746.plezy.model.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** Fork: all requests use MockEngine; server filtering and OriginalTitle survive the real transport/mappers. */
class SmartHomeTransportTest {
    @Test fun rankedQualityAndGenreFiltersReachTheServerAndOriginalTitleReachesCards() = runTest {
        val server = JellyfinTestServer()
        server.handler = { FakeResponse(body = """{"Items":[{"Id":"1","Type":"Movie","Name":"English name","OriginalTitle":"原題","CommunityRating":9,"UserData":{"Played":false}}],"TotalRecordCount":1}""") }
        val browse = JellyfinBrowse(server.core()) { SpecialsOrdering.RESPECT_SERVER }
        val page = browse.fetchLibraryPagedContent("library", LibraryQuery(kind = MediaKind.MOVIE, limit = 20, sort = LibrarySort("rating"),
            filters = listOf(LibraryFilter("unwatched", listOf("1")), LibraryFilter("videoResolution", listOf("4k")), LibraryFilter("genre", listOf("Drama")))))
        val query = server.single("/Items").query
        assertEquals("IsUnplayed", query["Filters"])
        assertEquals("CommunityRating", query["SortBy"])
        assertEquals("Descending", query["SortOrder"])
        assertEquals("true", query["Is4K"])
        assertEquals("Drama", query["Genres"])
        assertEquals("20", query["Limit"])
        assertTrue("OriginalTitle" in query.getValue("Fields"))
        assertEquals("原題", page.items.single().originalTitleSubtitle)
        server.http.close()
    }
    @Test fun nativeSearchSendsOriginalQueryAndDoesNotDiscardLocalizedTitles() = runTest {
        val server = JellyfinTestServer()
        server.handler = { request ->
            assertEquals("原題", request.query["SearchTerm"])
            FakeResponse(body = """{"Items":[{"Id":"1","Type":"Movie","Name":"English name","OriginalTitle":"原題"}],"TotalRecordCount":1}""")
        }
        val core = server.core()
        val search = JellyfinSearch(core, { listOf(MediaLibrary("library", BackendKind.JELLYFIN, "Movies", MediaKind.MOVIE)) },
            fetchItem = { error("unused") }, fetchChildren = { error("unused") }, stampLibrary = { it })
        val found = search.searchItems("原題")
        assertEquals("English name", found.single().title)
        assertEquals(found, rankMediaSearchResults(found, "原題"))
        assertEquals("library", server.single("/Items").query["ParentId"])
        server.http.close()
    }
    @Test fun popularGenresUseScopedServerCounts() = runTest {
        val server = JellyfinTestServer()
        server.handler = { FakeResponse(body = """{"Items":[{"Id":"genre","Name":"Drama","MovieCount":42,"SeriesCount":3}]}""") }
        val browse = JellyfinBrowse(server.core()) { SpecialsOrdering.RESPECT_SERVER }
        assertEquals(42, browse.fetchLibraryGenres("movies", MediaKind.MOVIE).single().itemCount)
        assertEquals("movies", server.single("/Genres").query["ParentId"])
        assertEquals("Movie", server.single("/Genres").query["IncludeItemTypes"])
        server.http.close()
    }
}
