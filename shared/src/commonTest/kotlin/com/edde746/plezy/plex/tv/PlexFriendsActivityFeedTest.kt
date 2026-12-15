package com.edde746.plezy.plex.tv

import com.edde746.plezy.catalog.CatalogSourceId
import com.edde746.plezy.catalog.catalogItem
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.playback.resolve.FakeHttp
import com.edde746.plezy.presentation.settings.SettingsMetadataRegistry
import com.edde746.plezy.settings.AppSettings
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fork: synthetic recorded-shape Plex community GraphQL fixtures; no real tokens or account data.
class PlexFriendsActivityFeedTest {
    private val session = PlexDiscoverSession("fixture-token", "fixture-client")

    private fun feed(available: Boolean = true, load: suspend () -> List<PlexFriendActivity>) = object : PlexFriendsActivityFeed {
        override val available = available
        override suspend fun watching(session: PlexDiscoverSession) = load()
    }

    @Test
    fun unavailableAndDisabledNeverResolveCredentialsOrCallTheFeed() = runTest {
        val source = feed { error("no network expected") }
        assertEquals(emptyList(), loadPlexFriendsActivity(false, source) { error("no credentials expected") })
        assertEquals(emptyList(), loadPlexFriendsActivity(true, UnavailablePlexFriendsActivityFeed) { error("no credentials expected") })
    }

    @Test
    fun nonPlexSessionAndFailuresHideTheShelf() = runTest {
        assertEquals(emptyList(), loadPlexFriendsActivity(true, feed { error("no network expected") }) { null })
        assertEquals(emptyList(), loadPlexFriendsActivity(true, feed { throw IllegalStateException("offline") }) { session })
    }

    @Test
    fun usesActiveUserAndRejectsOtherBackends() = runTest {
        val plex = PlexFriendActivity("Friend", MediaItem("1", BackendKind.PLEX, MediaKind.MOVIE))
        val other = plex.copy(item = plex.item.copy(backend = BackendKind.JELLYFIN))
        val source = object : PlexFriendsActivityFeed {
            override val available = true
            override suspend fun watching(session: PlexDiscoverSession): List<PlexFriendActivity> {
                assertEquals(this@PlexFriendsActivityFeedTest.session, session)
                return listOf(plex, other)
            }
        }
        assertEquals(listOf(plex), loadPlexFriendsActivity(true, source) { session })
    }

    @Test
    fun cancellationDoesNotBecomeAnEmptySuccess() = runTest {
        assertFailsWith<CancellationException> { loadPlexFriendsActivity(true, feed { throw CancellationException() }) { session } }
    }

    @Test
    fun communityFeedPostsPlexWebGraphQlQueryAndParsesRecordedShapeResponse() = runTest {
        var capturedBody: String? = null
        val http = FakeHttp(this) { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("community.plex.tv", request.url.host)
            assertEquals("/api", request.url.encodedPath)
            assertEquals("fixture-token", request.headers["X-Plex-Token"])
            assertEquals("fixture-client", request.headers["X-Plex-Client-Identifier"])
            assertEquals("en", request.headers["X-Plex-Language"])
            capturedBody = (request.body as io.ktor.http.content.TextContent).text
            respond(RECORDED_ACTIVITY_FEED_RESPONSE, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        try {
            val community = CommunityPlexFriendsActivityFeed(http.client, { "en" })
            assertTrue(community.available)
            val activities = loadPlexFriendsActivity(true, community) { session }

            val requestJson = Json.parseToJsonElement(assertNotNull(capturedBody)).jsonObject
            assertEquals("GetActivityFeed", requestJson["operationName"]?.jsonPrimitive?.content)
            val query = requestJson["query"]!!.jsonPrimitive.content
            assertTrue("activityFeed(" in query)
            assertTrue("... on ActivityWatchHistory" in query)
            assertTrue("... on ActivityRating" in query)
            val requestedTypes = requestJson["variables"]!!.jsonObject["types"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertTrue("WATCH_HISTORY" in requestedTypes)
            assertTrue("RATING" in requestedTypes)

            assertEquals(4, activities.size)

            // 1. Friend watched a movie
            val watchedMovie = activities[0]
            assertEquals("Alice", watchedMovie.friendName)
            assertEquals("https://plex.tv/users/alice/avatar?c=1", watchedMovie.friendAvatarUrl)
            assertEquals(PlexFriendAction.Watched, watchedMovie.action)
            assertEquals("watched", watchedMovie.actionLabel())
            assertEquals("Dune: Part Two", watchedMovie.item.title)
            assertEquals(MediaKind.MOVIE, watchedMovie.item.kind)
            assertEquals("plex://movie/5d7768ba9ab544002150885a", watchedMovie.item.guid)
            assertEquals("https://metadata-static.plex.tv/dune-poster.jpg", watchedMovie.item.thumbPath)
            val movieCatalog = assertNotNull(watchedMovie.item.catalogItem)
            assertEquals(CatalogSourceId.PLEX, movieCatalog.source)
            assertEquals("5d7768ba9ab544002150885a", movieCatalog.ids.plex)

            // 2. Friend rated a show 9/10 -> 4.5★ (fallback to username when displayName absent)
            val ratedShow = activities[1]
            assertEquals("bob_cinema", ratedShow.friendName)
            assertEquals("https://plex.tv/users/bob/avatar?c=2", ratedShow.friendAvatarUrl)
            assertEquals(PlexFriendAction.Rated(4.5), ratedShow.action)
            assertEquals("rated 4.5★", ratedShow.actionLabel())
            assertEquals("Severance", ratedShow.item.title)
            assertEquals(MediaKind.SHOW, ratedShow.item.kind)
            assertEquals("plex://show/5e162999d04a1b0041908c11", ratedShow.item.guid)

            // 3. Friend watched & rated a movie 8/10 -> 4★ (whole number formatting)
            val watchRated = activities[2]
            assertEquals("Cara", watchRated.friendName)
            assertEquals(PlexFriendAction.Rated(4.0), watchRated.action)
            assertEquals("rated 4★", watchRated.actionLabel())
            assertEquals("Arrival", watchRated.item.title)
            assertEquals("plex://movie/5d776b14ad5437001f79c6f8", watchRated.item.guid)

            // 4. Friend watched an episode -> resolves to parent show's Discover identity & poster
            val watchedEpisode = activities[3]
            assertEquals("Dan", watchedEpisode.friendName)
            assertEquals(PlexFriendAction.Watched, watchedEpisode.action)
            assertEquals("The Bear", watchedEpisode.item.title)
            assertEquals(MediaKind.SHOW, watchedEpisode.item.kind)
            assertEquals("plex://show/61a8b2c3d4e5f60012345678", watchedEpisode.item.guid)
            assertEquals("https://metadata-static.plex.tv/bear-show-poster.jpg", watchedEpisode.item.thumbPath)
            assertNull(watchedEpisode.friendAvatarUrl)
        } finally {
            http.client.close()
        }
    }

    @Test
    fun parserFiltersSelfMutedNonFriendsUnsupportedTypesAndDeduplicatesTitles() {
        val parsed = parsePlexFriendsActivity(RECORDED_ACTIVITY_FEED_RESPONSE, selfUserId = "self-uuid")
        // Self (friendStatus: null), muted friend, invite-pending stranger, watchlist event, zero-rated event,
        // and duplicate Dune: Part Two entry are all excluded.
        assertEquals(listOf("Dune: Part Two", "Severance", "Arrival", "The Bear"), parsed.map { it.item.title })
        assertTrue(parsed.none { it.friendName == "Me" || it.friendName == "Muted Mike" || it.friendName == "Stranger" })
    }

    @Test
    fun communityFeedHandlesHttpErrorsGraphQlErrorsAndMalformedJsonGracefully() = runTest {
        val cases = listOf(
            HttpStatusCode.Unauthorized to """{"error":"Unauthorized"}""",
            HttpStatusCode.InternalServerError to "upstream failure",
            HttpStatusCode.OK to """{"errors":[{"message":"Internal error"}]}""",
            HttpStatusCode.OK to "not-json{",
        )
        for ((status, body) in cases) {
            val http = FakeHttp(this) {
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            }
            try {
                val community = CommunityPlexFriendsActivityFeed(http.client, { "en" })
                assertEquals(emptyList(), loadPlexFriendsActivity(true, community) { session })
            } finally {
                http.client.close()
            }
        }
        assertFalse(session.toString().contains("fixture-token"))
    }

    @Test
    fun settingDefaultsOnForTvAndIsRegisteredWithMetadata() {
        assertNull(AppSettings.friendsActivity.default)
        assertTrue(AppSettings.friendsActivityOn(null, isTv = true))
        assertFalse(AppSettings.friendsActivityOn(null, isTv = false))
        assertFalse(AppSettings.friendsActivityOn(false, isTv = true))
        assertTrue(AppSettings.friendsActivityOn(true, isTv = false))
        assertTrue(AppSettings.friendsActivity in AppSettings.all)
        val meta = SettingsMetadataRegistry.metadata(AppSettings.friendsActivity, 0)
        assertEquals("Appearance", meta.section)
        assertEquals("tristate", meta.control)
        assertNotNull(meta.description)
    }

    companion object {
        private val RECORDED_ACTIVITY_FEED_RESPONSE = """
            {
              "data": {
                "activityFeed": {
                  "nodes": [
                    {
                      "__typename": "ActivityWatchHistory",
                      "id": "act-self",
                      "date": "2026-12-14T22:00:00Z",
                      "userV2": {
                        "id": "self-uuid",
                        "username": "me",
                        "displayName": "Me",
                        "avatar": "https://plex.tv/users/me/avatar",
                        "friendStatus": null,
                        "isMuted": false,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "5d7768000000000000000001",
                        "title": "Own Watch",
                        "key": "/library/metadata/5d7768000000000000000001",
                        "type": "MOVIE",
                        "year": 2024
                      }
                    },
                    {
                      "__typename": "ActivityWatchHistory",
                      "id": "act-1",
                      "date": "2026-12-14T21:30:00Z",
                      "userV2": {
                        "id": "u-alice",
                        "username": "alice_w",
                        "displayName": "Alice",
                        "avatar": "https://plex.tv/users/alice/avatar?c=1",
                        "friendStatus": "FRIENDS",
                        "isMuted": false,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "5d7768ba9ab544002150885a",
                        "title": "Dune: Part Two",
                        "key": "/library/metadata/5d7768ba9ab544002150885a",
                        "type": "MOVIE",
                        "year": 2024,
                        "images": {
                          "coverPoster": "https://metadata-static.plex.tv/dune-poster.jpg",
                          "art": "https://metadata-static.plex.tv/dune-art.jpg"
                        }
                      }
                    },
                    {
                      "__typename": "ActivityRating",
                      "id": "act-1-dup",
                      "date": "2026-12-14T20:00:00Z",
                      "rating": 10,
                      "userV2": {
                        "id": "u-other",
                        "username": "other",
                        "displayName": "Other Friend",
                        "friendStatus": "FRIENDS",
                        "isMuted": false,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "5d7768ba9ab544002150885a",
                        "title": "Dune: Part Two",
                        "key": "/library/metadata/5d7768ba9ab544002150885a",
                        "type": "MOVIE",
                        "year": 2024
                      }
                    },
                    {
                      "__typename": "ActivityRating",
                      "id": "act-2",
                      "date": "2026-12-14T19:00:00Z",
                      "rating": 9,
                      "userV2": {
                        "id": "u-bob",
                        "username": "bob_cinema",
                        "displayName": null,
                        "avatar": "https://plex.tv/users/bob/avatar?c=2",
                        "friendStatus": "FRIENDS",
                        "isMuted": false,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "5e162999d04a1b0041908c11",
                        "title": "Severance",
                        "key": "/library/metadata/5e162999d04a1b0041908c11",
                        "type": "SHOW",
                        "year": 2022,
                        "images": {
                          "thumbnail": "https://metadata-static.plex.tv/severance-thumb.jpg"
                        }
                      }
                    },
                    {
                      "__typename": "ActivityWatchRating",
                      "id": "act-3",
                      "date": "2026-12-14T18:00:00Z",
                      "rating": 8,
                      "userV2": {
                        "id": "u-cara",
                        "username": "cara",
                        "displayName": "Cara",
                        "avatar": "https://plex.tv/users/cara/avatar?c=3",
                        "friendStatus": "FRIENDS",
                        "isMuted": false,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "5d776b14ad5437001f79c6f8",
                        "title": "Arrival",
                        "key": "/library/metadata/5d776b14ad5437001f79c6f8",
                        "type": "MOVIE",
                        "year": 2016,
                        "images": {
                          "coverPoster": "https://metadata-static.plex.tv/arrival-poster.jpg"
                        }
                      }
                    },
                    {
                      "__typename": "ActivityWatchSession",
                      "id": "act-4",
                      "date": "2026-12-14T17:00:00Z",
                      "episodeCount": 3,
                      "userV2": {
                        "id": "u-dan",
                        "username": "dan",
                        "displayName": "Dan",
                        "avatar": null,
                        "friendStatus": "FRIENDS",
                        "isMuted": false,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "61a8b2c3d4e5f60099999999",
                        "title": "System",
                        "key": "/library/metadata/61a8b2c3d4e5f60099999999",
                        "type": "EPISODE",
                        "index": 1,
                        "parent": {
                          "index": 1,
                          "title": "Season 1",
                          "key": "/library/metadata/61a8b2c3d4e5f60088888888",
                          "type": "SEASON"
                        },
                        "grandparent": {
                          "title": "The Bear",
                          "key": "/library/metadata/61a8b2c3d4e5f60012345678",
                          "type": "SHOW",
                          "publishedAt": "2022-06-23",
                          "images": {
                            "coverPoster": "https://metadata-static.plex.tv/bear-show-poster.jpg",
                            "art": "https://metadata-static.plex.tv/bear-show-art.jpg"
                          }
                        }
                      }
                    },
                    {
                      "__typename": "ActivityWatchHistory",
                      "id": "act-muted",
                      "date": "2026-12-14T16:00:00Z",
                      "userV2": {
                        "id": "u-muted",
                        "username": "mike",
                        "displayName": "Muted Mike",
                        "friendStatus": "FRIENDS",
                        "isMuted": true,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "5d776b14ad5437001f790001",
                        "title": "Muted Film",
                        "type": "MOVIE"
                      }
                    },
                    {
                      "__typename": "ActivityWatchHistory",
                      "id": "act-stranger",
                      "date": "2026-12-14T15:00:00Z",
                      "userV2": {
                        "id": "u-stranger",
                        "username": "stranger",
                        "displayName": "Stranger",
                        "friendStatus": "INVITE_SENT",
                        "isMuted": false,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "5d776b14ad5437001f790002",
                        "title": "Stranger Film",
                        "type": "MOVIE"
                      }
                    },
                    {
                      "__typename": "ActivityWatchlist",
                      "id": "act-watchlist",
                      "date": "2026-12-14T14:00:00Z",
                      "userV2": {
                        "id": "u-alice",
                        "username": "alice_w",
                        "displayName": "Alice",
                        "friendStatus": "FRIENDS",
                        "isMuted": false,
                        "isHidden": false,
                        "isBlocked": false
                      },
                      "metadataItem": {
                        "id": "5d776b14ad5437001f790003",
                        "title": "Watchlisted Film",
                        "type": "MOVIE"
                      }
                    }
                  ],
                  "pageInfo": {
                    "endCursor": "cursor-1",
                    "hasNextPage": false
                  }
                }
              }
            }
        """.trimIndent()
    }
}
