package com.edde746.plezy.youtube

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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

    // Fork: built-in public instance pool spans both Piped and Invidious with valid HTTPS URLs.
    @Test
    fun builtInPublicInstancesCoverBothPipedAndInvidious() {
        val instances = YouTubeClient.PUBLIC_INSTANCES
        assertTrue(instances.size in 6..12, "Expected 6-12 built-in public instances, got ${instances.size}")
        assertTrue(instances.any { it.kind == YouTubeInstanceKind.PIPED }, "Expected Piped instances in built-in pool")
        assertTrue(instances.any { it.kind == YouTubeInstanceKind.INVIDIOUS }, "Expected Invidious instances in built-in pool")
        assertEquals(instances.size, instances.map { it.url }.distinct().size, "Duplicate built-in instances")
        instances.forEach { instance ->
            assertEquals(instance.url, YouTubeClient.normalizeInstanceUrl(instance.url))
            assertTrue(instance.url.startsWith("https://"), "Expected HTTPS for ${instance.url}")
        }
    }

    // Fork: automatic failover tries instances in order across HTTP errors and short timeouts.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun failoverOrderSkipsErrorsAndTimeoutsUntilWorkingInstance() = runTest {
        val triedHosts = mutableListOf<String>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        val pool = listOf(
            YouTubeInstance("https://down1.example", YouTubeInstanceKind.PIPED),
            YouTubeInstance("https://slow2.example", YouTubeInstanceKind.INVIDIOUS),
            YouTubeInstance("https://ok3.example", YouTubeInstanceKind.INVIDIOUS),
        )
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                triedHosts += request.url.host
                when (request.url.host) {
                    "down1.example" -> respond("Bad Gateway", HttpStatusCode.BadGateway)
                    "slow2.example" -> {
                        delay(500L)
                        respond("""[]""", HttpStatusCode.OK, jsonHeaders)
                    }
                    "ok3.example" -> respond(
                        content = """[{"type":"video","videoId":"okVideo0001","title":"Recovered Video","author":"Ch3","lengthSeconds":90}]""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                    else -> respond("Not Found", HttpStatusCode.NotFound)
                }
            }
        }
        val client = YouTubeClient(
            http = HttpClient(engine),
            parseDispatcher = dispatcher,
            builtInInstances = pool,
            requestTimeoutMs = 100L,
            invidiousDirectoryUrl = null,
        )

        val result = client.trendingWithFailover()
        assertEquals(listOf("down1.example", "slow2.example", "ok3.example"), triedHosts)
        assertEquals("https://ok3.example", result.instanceUrl)
        assertEquals(listOf("okVideo0001"), result.videos.map { it.videoId })
    }

    // Fork: working instance is persisted and tried first on subsequent requests and fresh client instances.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun remembersLastWorkingInstanceAndTriesItFirstNextTime() = runTest {
        var persisted: String? = null
        val triedHosts = mutableListOf<String>()
        var secondIsDown = false
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        val pool = listOf(
            YouTubeInstance("https://first.example", YouTubeInstanceKind.PIPED),
            YouTubeInstance("https://second.example", YouTubeInstanceKind.INVIDIOUS),
            YouTubeInstance("https://third.example", YouTubeInstanceKind.PIPED),
        )
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                triedHosts += request.url.host
                when (request.url.host) {
                    "first.example" -> respond("Down", HttpStatusCode.ServiceUnavailable)
                    "second.example" -> if (secondIsDown) {
                        respond("Now down", HttpStatusCode.BadGateway)
                    } else {
                        respond(
                            content = """[{"type":"video","videoId":"secondVid01","title":"Second","author":"Ch2","lengthSeconds":60}]""",
                            status = HttpStatusCode.OK,
                            headers = jsonHeaders,
                        )
                    }
                    "third.example" -> respond(
                        content = """{"items":[{"type":"stream","url":"/watch?v=thirdVid001","title":"Third","uploaderName":"Ch3","duration":75}]}""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                    else -> respond("Not Found", HttpStatusCode.NotFound)
                }
            }
        }
        fun makeClient() = YouTubeClient(
            http = HttpClient(engine),
            parseDispatcher = dispatcher,
            builtInInstances = pool,
            requestTimeoutMs = 200L,
            invidiousDirectoryUrl = null,
            readLastWorking = { persisted },
            saveLastWorking = { persisted = it },
        )

        val firstClient = makeClient()
        val res1 = firstClient.trendingWithFailover()
        assertEquals("https://second.example", res1.instanceUrl)
        assertEquals("https://second.example", persisted)
        assertEquals(listOf("first.example", "second.example"), triedHosts)

        // Fresh client simulates app restart: persisted working instance is tried first with no failed probe.
        triedHosts.clear()
        val restartedClient = makeClient()
        val res2 = restartedClient.searchWithFailover("shield")
        assertEquals("https://second.example", res2.instanceUrl)
        assertEquals(listOf("second.example"), triedHosts)

        // When the remembered instance later goes down, failover moves to remaining instances and updates persistence.
        triedHosts.clear()
        secondIsDown = true
        val res3 = restartedClient.searchWithFailover("shield")
        assertEquals("https://third.example", res3.instanceUrl)
        assertEquals("https://third.example", persisted)
        assertEquals(listOf("second.example", "first.example", "third.example"), triedHosts)
    }

    // Fork: user-configured custom instance is always tried first, falling back to remembered and built-in on failure.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun customInstanceIsTriedFirstAndFallsBackToRememberedThenBuiltIn() = runTest {
        var persisted: String? = "https://remembered.example"
        val triedHosts = mutableListOf<String>()
        var customFails = false
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        val pool = listOf(
            YouTubeInstance("https://builtin.example", YouTubeInstanceKind.PIPED),
            YouTubeInstance("https://remembered.example", YouTubeInstanceKind.INVIDIOUS),
        )
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                triedHosts += request.url.host
                when (request.url.host) {
                    "custom.example" -> if (customFails) {
                        respond("Down", HttpStatusCode.ServiceUnavailable)
                    } else {
                        respond(
                            content = """[{"type":"video","videoId":"customVid01","title":"Custom","author":"Me","lengthSeconds":120}]""",
                            status = HttpStatusCode.OK,
                            headers = jsonHeaders,
                        )
                    }
                    "remembered.example" -> respond(
                        content = """[{"type":"video","videoId":"rememVid001","title":"Remembered","author":"Rem","lengthSeconds":130}]""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                    else -> respond("Not Found", HttpStatusCode.NotFound)
                }
            }
        }
        val client = YouTubeClient(
            http = HttpClient(engine),
            parseDispatcher = dispatcher,
            builtInInstances = pool,
            requestTimeoutMs = 200L,
            invidiousDirectoryUrl = null,
            readLastWorking = { persisted },
            saveLastWorking = { persisted = it },
        )

        val customOk = client.trendingWithFailover(customInstanceUrl = "https://custom.example")
        assertEquals("https://custom.example", customOk.instanceUrl)
        assertEquals(listOf("custom.example"), triedHosts)

        // Reset persisted to remembered.example and make custom fail: order must be custom -> remembered.
        persisted = "https://remembered.example"
        triedHosts.clear()
        customFails = true
        val fallback = client.trendingWithFailover(customInstanceUrl = "https://custom.example")
        assertEquals("https://remembered.example", fallback.instanceUrl)
        assertEquals(listOf("custom.example", "remembered.example"), triedHosts)
    }

    // Fork: runtime Invidious directory extends the list when built-in instances fail.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun runtimeInvidiousDiscoveryExtendsListWhenBuiltInInstancesFail() = runTest {
        val triedHosts = mutableListOf<String>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        val directoryJson = """
            [
              ["noapi.example", {"type": "https", "uri": "https://noapi.example", "api": false, "monitor": {"down": false, "uptime": 100.0}}],
              ["onion.onion", {"type": "onion", "uri": "http://onion.onion", "api": true}],
              ["down-dir.example", {"type": "https", "uri": "https://down-dir.example", "api": true, "monitor": {"down": true, "uptime": 99.0}}],
              ["live-dir.example", {"type": "https", "uri": "https://live-dir.example", "api": true, "monitor": {"down": false, "uptime": 99.5}}]
            ]
        """.trimIndent()
        val pool = listOf(YouTubeInstance("https://dead-builtin.example", YouTubeInstanceKind.PIPED))
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                triedHosts += request.url.host
                when (request.url.host) {
                    "dead-builtin.example" -> respond("Down", HttpStatusCode.BadGateway)
                    "api.invidious.io" -> respond(directoryJson, HttpStatusCode.OK, jsonHeaders)
                    "live-dir.example" -> respond(
                        content = """[{"type":"video","videoId":"dirVideo001","title":"From Directory","author":"Dir","lengthSeconds":80}]""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                    else -> respond("Not Found", HttpStatusCode.NotFound)
                }
            }
        }
        val client = YouTubeClient(
            http = HttpClient(engine),
            parseDispatcher = dispatcher,
            builtInInstances = pool,
            requestTimeoutMs = 200L,
            discoveryTimeoutMs = 200L,
        )

        val result = client.trendingWithFailover()
        assertEquals("https://live-dir.example", result.instanceUrl)
        assertEquals(listOf("dead-builtin.example", "api.invidious.io", "live-dir.example"), triedHosts)
        assertEquals(listOf("dirVideo001"), result.videos.map { it.videoId })
    }

    // Fork: all-fail exception is thrown only after every candidate instance has been tried.
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun throwsAllInstancesFailedExceptionOnlyWhenEveryInstanceFails() = runTest {
        val triedHosts = mutableListOf<String>()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val pool = listOf(
            YouTubeInstance("https://fail1.example", YouTubeInstanceKind.PIPED),
            YouTubeInstance("https://fail2.example", YouTubeInstanceKind.INVIDIOUS),
        )
        val engine = MockEngine.create {
            this.dispatcher = dispatcher
            addHandler { request ->
                triedHosts += request.url.host
                respond("Unavailable", HttpStatusCode.ServiceUnavailable)
            }
        }
        val client = YouTubeClient(
            http = HttpClient(engine),
            parseDispatcher = dispatcher,
            builtInInstances = pool,
            requestTimeoutMs = 200L,
            invidiousDirectoryUrl = null,
        )

        val ex = assertFailsWith<YouTubeAllInstancesFailedException> {
            client.trendingWithFailover(customInstanceUrl = "https://custom-fail.example")
        }
        assertEquals(listOf("custom-fail.example", "fail1.example", "fail2.example"), triedHosts)
        assertEquals(
            listOf("https://custom-fail.example", "https://fail1.example", "https://fail2.example"),
            ex.attemptedUrls,
        )
    }
}
