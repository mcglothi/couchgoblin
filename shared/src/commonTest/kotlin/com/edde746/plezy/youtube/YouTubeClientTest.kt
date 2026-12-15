package com.edde746.plezy.youtube

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YouTubeClientTest {
    @Test
    fun normalizeInstanceUrlAcceptsValidUrlsAndRejectsUnsafeInputs() {
        assertEquals("https://pipedapi.kavin.rocks", YouTubeClient.normalizeInstanceUrl("  https://pipedapi.kavin.rocks/  "))
        assertEquals("https://inv.nadeko.net", YouTubeClient.normalizeInstanceUrl("inv.nadeko.net/"))
        assertEquals("http://192.168.1.50:3000", YouTubeClient.normalizeInstanceUrl("http://192.168.1.50:3000/"))
        assertNull(YouTubeClient.normalizeInstanceUrl(""))
        assertNull(YouTubeClient.normalizeInstanceUrl("   "))
        assertNull(YouTubeClient.normalizeInstanceUrl("javascript:alert(1)"))
        assertNull(YouTubeClient.normalizeInstanceUrl("ftp://example.com"))
        assertNull(YouTubeClient.normalizeInstanceUrl("https://user:pass@inv.nadeko.net"))
        assertNull(YouTubeClient.normalizeInstanceUrl("https://inv.nadeko.net?foo=bar"))
        assertNull(YouTubeClient.normalizeInstanceUrl("https://inv.nadeko.net#frag"))
    }

    @Test
    fun extractVideoIdAndWatchUrlValidateIds() {
        assertEquals("dQw4w9WgXcQ", YouTubeClient.extractVideoId("dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeClient.extractVideoId("/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeClient.extractVideoId("/watch?v=dQw4w9WgXcQ&t=42"))
        assertEquals("abc_123-XYZ", YouTubeClient.extractVideoId("/shorts/abc_123-XYZ"))
        assertEquals("dQw4w9WgXcQ", YouTubeClient.extractVideoId("https://youtu.be/dQw4w9WgXcQ?si=1"))
        assertNull(YouTubeClient.extractVideoId(""))
        assertNull(YouTubeClient.extractVideoId("/channel/UC123"))
        assertNull(YouTubeClient.extractVideoId("bad id with spaces"))

        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", YouTubeClient.watchUrl("dQw4w9WgXcQ"))
        assertNull(YouTubeClient.watchUrl(""))
        assertNull(YouTubeClient.watchUrl("https://evil.example/stream.m3u8"))
    }

    @Test
    fun formatDurationHandlesSecondsHoursLiveAndUnknown() {
        assertEquals("0:05", YouTubeClient.formatDuration(5))
        assertEquals("3:32", YouTubeClient.formatDuration(212))
        assertEquals("1:05:09", YouTubeClient.formatDuration(3909))
        assertEquals("LIVE", YouTubeClient.formatDuration(0, isLive = true))
        assertEquals("LIVE", YouTubeClient.formatDuration(-1, isLive = false))
        assertNull(YouTubeClient.formatDuration(null))
        assertNull(YouTubeClient.formatDuration(0))
    }

    @Test
    fun parsePipedTrendingAndSearchExtractsVideosOnly() {
        val trendingJson = """
            [
              {
                "url": "/watch?v=dQw4w9WgXcQ",
                "title": "Test Video",
                "thumbnail": "https://pipedproxy.kavin.rocks/vi/dQw4w9WgXcQ/hqdefault.jpg",
                "uploaderName": "Demo Channel",
                "duration": 212,
                "views": 150000,
                "uploadedDate": "2 days ago"
              },
              {
                "url": "/watch?v=liveStream1",
                "title": "Live News",
                "thumbnail": "/vi/liveStream1/hqdefault.jpg",
                "uploaderName": "News TV",
                "duration": -1
              }
            ]
        """.trimIndent()
        val trending = YouTubeClient.parsePipedTrending(trendingJson, "https://pipedapi.kavin.rocks")
        assertEquals(2, trending.size)
        assertEquals("dQw4w9WgXcQ", trending[0].videoId)
        assertEquals("Test Video", trending[0].title)
        assertEquals("Demo Channel", trending[0].channel)
        assertEquals("3:32", trending[0].formattedDuration)
        assertEquals("https://pipedproxy.kavin.rocks/vi/dQw4w9WgXcQ/hqdefault.jpg", trending[0].thumbnailUrl)
        assertEquals("LIVE", trending[1].formattedDuration)
        assertEquals("https://pipedapi.kavin.rocks/vi/liveStream1/hqdefault.jpg", trending[1].thumbnailUrl)

        val searchJson = """
            {
              "items": [
                {
                  "type": "channel",
                  "url": "/channel/UC123",
                  "name": "Some Channel"
                },
                {
                  "type": "stream",
                  "url": "/watch?v=abc12345678",
                  "title": "Shield TV Review",
                  "thumbnail": "https://pipedproxy.kavin.rocks/vi/abc12345678/hqdefault.jpg",
                  "uploaderName": "Tech Reviews",
                  "duration": 605,
                  "uploadedDate": "1 week ago"
                }
              ]
            }
        """.trimIndent()
        val results = YouTubeClient.parsePipedSearch(searchJson, "https://pipedapi.kavin.rocks")
        assertEquals(1, results.size)
        assertEquals("abc12345678", results[0].videoId)
        assertEquals("10:05", results[0].formattedDuration)
    }

    @Test
    fun parseInvidiousVideosHandlesThumbnailsAndFiltersNonVideos() {
        val invidiousJson = """
            [
              {
                "type": "channel",
                "author": "Skip Me",
                "authorId": "UC000"
              },
              {
                "type": "video",
                "videoId": "xyz98765432",
                "title": "Invidious Sample",
                "author": "Open Source TV",
                "lengthSeconds": 3661,
                "publishedText": "3 days ago",
                "viewCount": 42000,
                "videoThumbnails": [
                  { "quality": "default", "url": "/vi/xyz98765432/default.jpg", "width": 120, "height": 90 },
                  { "quality": "medium", "url": "/vi/xyz98765432/mqdefault.jpg", "width": 320, "height": 180 },
                  { "quality": "high", "url": "/vi/xyz98765432/hqdefault.jpg", "width": 480, "height": 360 }
                ]
              },
              {
                "type": "video",
                "videoId": "noThumb1234",
                "title": "Fallback Thumb",
                "author": "Creator",
                "lengthSeconds": 90,
                "liveNow": true,
                "videoThumbnails": []
              }
            ]
        """.trimIndent()
        val videos = YouTubeClient.parseInvidiousVideos(invidiousJson, "https://inv.nadeko.net")
        assertEquals(2, videos.size)
        assertEquals("xyz98765432", videos[0].videoId)
        assertEquals("Invidious Sample", videos[0].title)
        assertEquals("Open Source TV", videos[0].channel)
        assertEquals("1:01:01", videos[0].formattedDuration)
        assertEquals("https://inv.nadeko.net/vi/xyz98765432/hqdefault.jpg", videos[0].thumbnailUrl)
        assertEquals("https://i.ytimg.com/vi/noThumb1234/hqdefault.jpg", videos[1].thumbnailUrl)
        assertEquals("LIVE", videos[1].formattedDuration)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun clientCallsPipedAndInvidiousEndpointsAndHandlesFailure() = runTest {
        val seenPaths = mutableListOf<String>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                seenPaths += "${request.url.host}${request.url.encodedPath}?${request.url.encodedQuery}"
                val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                when {
                    request.url.host == "pipedapi.kavin.rocks" && request.url.encodedPath == "/trending" -> respond(
                        content = """[{"url":"/watch?v=pipedTrend1","title":"Piped Trending","uploaderName":"Ch1","duration":120}]""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                    request.url.host == "inv.nadeko.net" && request.url.encodedPath == "/api/v1/search" -> respond(
                        content = """[{"type":"video","videoId":"invSearch11","title":"Inv Result","author":"Ch2","lengthSeconds":45}]""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                    request.url.host == "down.example" -> respond(
                        content = "Service Unavailable",
                        status = HttpStatusCode.ServiceUnavailable,
                    )
                    else -> respond(content = "Not Found", status = HttpStatusCode.NotFound)
                }
            }
        }
        val client = YouTubeClient(HttpClient(engine), parseDispatcher = dispatcher)

        val trending = client.trending("https://pipedapi.kavin.rocks")
        assertEquals(listOf("pipedTrend1"), trending.map { it.videoId })

        val search = client.search("https://inv.nadeko.net", "kotlin tv")
        assertEquals(listOf("invSearch11"), search.map { it.videoId })
        assertTrue(seenPaths.any { it.startsWith("inv.nadeko.net/api/v1/search") && "q=kotlin+tv" in it || "q=kotlin%20tv" in it })

        assertFailsWith<YouTubeApiException> {
            client.trending("https://down.example")
        }
    }
}
