package com.edde746.plezy.plex.tv

import com.edde746.plezy.catalog.plex.PlexCatalogSource
import com.edde746.plezy.playback.resolve.FakeHttp
import com.edde746.plezy.presentation.explore.catalogBadges
import com.edde746.plezy.presentation.explore.CatalogSourcesState
import com.edde746.plezy.strings.T
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*
import kotlin.time.Clock

// Fork: VOD contract fixtures are synthetic and contain no account credentials.
class PlexVodIntegrationTest {
    private val movie = """{"ratingKey":"m1","type":"movie","title":"Free Movie","thumb":"https://images.plex.tv/poster.jpg"}"""
    private val descriptor = """{"MediaProvider":{"identifier":"tv.plex.provider.vod","Feature":[{"type":"content","Directory":[{"Pivot":[{"id":"featured","title":"Featured","type":"hub","key":"/hubs/movies"},{"id":"paid","title":"Rentals","type":"hub","requires":"tvod","key":"/paid"},{"id":"categories","title":"Categories","type":"list","key":"/categories"}]}]}]}}"""

    @Test fun browsesFreeHubsAndCategoriesWithAccountHeaders() = runTest {
        val paths = mutableListOf<String>()
        val http = FakeHttp(this) { request ->
            assertEquals("vod.provider.plex.tv", request.url.host)
            assertEquals("fixture-token", request.headers["X-Plex-Token"])
            assertEquals("fixture-client", request.headers["X-Plex-Client-Identifier"])
            assertEquals("en", request.headers["X-Plex-Language"])
            paths += request.url.encodedPath
            val body = when (request.url.encodedPath) {
                "/" -> descriptor
                "/hubs/movies" -> """{"MediaContainer":{"Hub":[{"title":"Featured","hubIdentifier":"featured","key":"/featured","more":true,"Metadata":[$movie]},{"title":"Shows","hubIdentifier":"shows","Metadata":[{"ratingKey":"s1","type":"show","title":"Free Show"}]}]}}"""
                "/categories" -> """{"MediaContainer":{"Directory":[{"key":"/category/action","title":"Action"}]}}"""
                "/category/action" -> """{"MediaContainer":{"Metadata":[$movie]}}"""
                else -> error("Unexpected provider path")
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val source = PlexCatalogSource(PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" }), vod = true)
        val hubs = source.fetchHubs()
        assertEquals(listOf("Featured", "Shows", "Action"), hubs.map { it.title })
        assertTrue(hubs.first().page.hasMore)
        val item = hubs.first().page.items.single()
        assertEquals("vod:m1", item.ids.plex)
        val activation = com.edde746.plezy.presentation.browse.activationOf(item.toMediaItem(), false, com.edde746.plezy.settings.ContinueWatchingAction.entries.first(), com.edde746.plezy.settings.EpisodeAction.entries.first())
        assertEquals(com.edde746.plezy.presentation.browse.ItemActivation.Open(com.edde746.plezy.presentation.navigation.Route.CatalogDetail(item)), activation)
        assertNotEquals(item.identityKey, item.copy(ids = item.ids.copy(plex = "m1")).identityKey)
        assertEquals(T.freePlex.badge, catalogBadges(item, Clock.System.now()).first())
        assertNull(CatalogSourcesState(listOf(source)).watchlistSourceFor(item))
        assertFalse(source.supportsWatchlist)
        assertFalse("/paid" in paths)
        http.client.close()
    }

    @Test fun freeSearchUsesDiscoverAvodAndDetailRemainsOnVod() = runTest {
        val http = FakeHttp(this) { request ->
            if (request.url.encodedPath == "/library/search") {
                assertEquals("discover.provider.plex.tv", request.url.host)
                assertEquals("discover,PLEXAVOD", request.url.parameters["searchProviders"])
            } else assertEquals("vod.provider.plex.tv", request.url.host)
            val body = when (request.url.encodedPath) {
                "/library/search" -> """{"MediaContainer":{"SearchResults":[{"id":"plexavod","SearchResult":[{"Metadata":{"ratingKey":"d9","type":"movie","title":"Paid Movie"}},{"Metadata":{"ratingKey":"d1","type":"show","title":"Free Show","playableKey":"provider://tv.plex.provider.vod/library/metadata/s1"}}]}]}}"""
                "/library/metadata/s1" -> """{"MediaContainer":{"Metadata":[{"ratingKey":"s1","type":"show","title":"Free Show","summary":"Provider synopsis"}]}}"""
                "/library/metadata/s1/children" -> """{"MediaContainer":{"Metadata":[{"ratingKey":"season1","type":"season","title":"Season 1"}]}}"""
                else -> error("Unexpected provider path")
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
        val item = PlexCatalogSource(client, vod = true).search("Free").single()
        // The normal Discover source owns the shared detail screen and routes VOD identities correctly.
        val detail = PlexCatalogSource(client).fetchDetail(item)
        assertEquals("Provider synopsis", detail.item.overview)
        assertEquals("vod:season1", detail.relations.single().items.single().ids.plex)
        assertEquals(com.edde746.plezy.model.MediaKind.SEASON, detail.relations.single().items.single().kind)
        http.client.close()
    }

    @Test fun decisionUsesMediaPartsAndKeepsTokenOffCdn() = runTest {
        val http = FakeHttp(this) { request ->
            assertEquals("fixture-token", request.headers["X-Plex-Token"])
            val metadata = if (request.url.encodedPath.endsWith("decision")) {
                assertEquals("/library/metadata/m1", request.url.parameters["path"])
                assertEquals("hls", request.url.parameters["protocol"])
                """{"Media":[{"Part":[{"key":"https://cdn.example/clear.m3u8?signature=fixture"}]}]}"""
            } else movie
            respond("""{"MediaContainer":{"Metadata":[$metadata]}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
        val stream = assertNotNull(client.resolveVodStream("m1"))
        assertEquals("https://cdn.example/clear.m3u8?signature=fixture", stream.url)
        assertTrue(stream.headers.isEmpty())
        assertFalse(stream.toString().contains("signature"))
        http.client.close()
    }

    @Test fun providerPartsUseQueryTokenAndShowsResolveTheirFirstEpisode() = runTest {
        val paths = mutableListOf<String>()
        val http = FakeHttp(this) { request ->
            paths += request.url.encodedPath
            val data = when (request.url.encodedPath) {
                "/library/metadata/s1" -> """{"ratingKey":"s1","type":"show"}"""
                "/library/metadata/s1/allLeaves" -> """{"ratingKey":"e1","type":"episode"}"""
                "/video/:/transcode/universal/decision" -> {
                    assertEquals("/library/metadata/e1", request.url.parameters["path"])
                    """{"Media":[{"Part":[{"key":"/library/parts/clear.m3u8"}]}]}"""
                }
                else -> error("Unexpected provider path")
            }
            respond("""{"MediaContainer":{"Metadata":[$data]}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
        val stream = assertNotNull(client.resolveVodStream("s1"))
        assertEquals("fixture-token", io.ktor.http.Url(stream.url).parameters["X-Plex-Token"])
        assertNull(stream.headers["X-Plex-Token"])
        assertEquals("fixture-client", stream.headers["X-Plex-Client-Identifier"])
        assertTrue("/library/metadata/s1/allLeaves" in paths)
        assertFalse(com.edde746.plezy.playback.session.PlayRequest.Url(stream.url, stream.headers).toString().contains("fixture-token"))
        http.client.close()
    }

    @Test fun rejectedDecisionsAndEncryptedPartsDoNotLaunch() = runTest {
        for (decision in listOf(
            """{"generalDecisionCode":2000,"Metadata":[{"Media":[{"Part":[{"key":"https://cdn.example/clear.m3u8"}]}]}]}""",
            """{"Metadata":[{"Media":[{"drm":"widevine","Part":[{"key":"https://cdn.example/encrypted.mpd"}]}]}]}""",
        )) {
            val http = FakeHttp(this) { request ->
                val container = if (request.url.encodedPath.endsWith("decision")) decision else """{"Metadata":[$movie]}"""
                respond("""{"MediaContainer":$container}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
            val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
            assertNull(client.resolveVodStream("m1"))
            http.client.close()
        }
    }

    @Test fun rejectsDrmAndUnsafeMediaParts() {
        for (media in listOf(
            """{"drm":true,"Part":[{"key":"https://cdn.example/encrypted.mpd"}]}""",
            """{"Part":[{"drmType":"widevine","key":"https://cdn.example/encrypted.mpd"}]}""",
            """{"Part":[{"key":"http://cdn.example/insecure.mp4"}]}""",
            """{"Part":[{"key":"file:///private/movie.mp4"}]}""",
            """{"Part":[{"key":"//other.example/movie.mp4"}]}""",
        )) assertNull(vodPartUrl(Json.parseToJsonElement("""{"Media":[$media]}""").jsonObject))
        assertEquals("https://vod.provider.plex.tv/library/parts/1/file", vodPartUrl(Json.parseToJsonElement("""{"Media":[{"Part":[{"key":"/library/parts/1/file"}]}]}""").jsonObject))
    }
}
