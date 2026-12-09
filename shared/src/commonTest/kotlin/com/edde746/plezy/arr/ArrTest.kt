package com.edde746.plezy.arr

import com.edde746.plezy.backend.net.MockServer
import com.edde746.plezy.presentation.arr.ArrStore
import com.edde746.plezy.secrets.MemorySecretStore
import com.edde746.plezy.seerr.json
import com.edde746.plezy.seerr.jsonObject
import com.edde746.plezy.net.PlezyHttpClient
import io.ktor.client.engine.config
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant

/** Fork: direct media managers use secure profile scope, bounded reads and the actual v3 payload shapes. */
class ArrTest {
    /** Fork: replacing an unreachable host cancels its read and saves the new connection. */
    @Test
    fun connectionReplacementInterruptsAnUnreachableHost(): Unit = runTest {
        val connections = ArrConnections(MemorySecretStore(), "tim")
        connections.put(ArrService.SONARR, ArrConnection("https://unreachable.example", "test-key"))
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val server = MockServer(this) { req ->
            if (req.url.host == "unreachable.example") {
                started.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
            if (req.url.encodedPath.endsWith("queue")) json("""{"totalRecords":0,"records":[]}""") else json("[]")
        }
        val store = ArrStore(connections, server.http, backgroundScope, kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        started.await()
        store.connect(ArrService.SONARR, "https://fixed.example", "replacement-key")
        val state = store.state.first { !it.loading }
        assertEquals("https://fixed.example", connections.get(ArrService.SONARR)?.url)
        assertNull(state.services.first().error)
        store.close()
        server.http.close()
    }

    @Test
    fun `connections retain base paths and isolate profiles and services`(): Unit = runTest {
        val secrets = MemorySecretStore()
        val tim = ArrConnections(secrets, "tim")
        val guest = ArrConnections(secrets, "guest")
        val connection = ArrConnection("https://arr.example/proxy/", "test-api-key")
        tim.put(ArrService.SONARR, connection)
        assertEquals("https://arr.example/proxy", tim.get(ArrService.SONARR)?.url)
        assertEquals("test-api-key", tim.get(ArrService.SONARR)?.apiKey)
        assertNull(guest.get(ArrService.SONARR))
        assertNull(tim.get(ArrService.RADARR))
        assertFalse(connection.toString().contains("test-api-key"))
        tim.delete(ArrService.SONARR)
        assertNull(tim.get(ArrService.SONARR))
    }

    @Test
    fun `urls reject credentials queries fragments and unsupported schemes`() {
        for (url in listOf("file:///tmp/test", "https://user:secret@arr.example", "https://arr.example?apikey=x", "https://arr.example#fragment")) {
            assertFailsWith<IllegalArgumentException> { ArrConnection(url, "key") }
        }
        assertFailsWith<IllegalArgumentException> { ArrConnection("https://arr.example", " ") }
    }

    @Test
    fun `movie and episode queues use sizes and handle missing or invalid sizes`() {
        val movie = parseQueueItem(jsonObject("""{"id":1,"movie":{"title":"Dune"},"title":"release.name","size":1000,"sizeleft":250,"timeleft":"00:12:30","status":"downloading"}"""), ArrService.RADARR)!!
        assertEquals("Dune", movie.title)
        assertEquals(.75f, movie.progress)
        assertEquals("00:12:30", movie.timeLeft)
        val episode = parseQueueItem(jsonObject("""{"id":2,"series":{"title":"Andor"},"episode":{"seasonNumber":2,"episodeNumber":3},"size":2000,"sizeleft":1000}"""), ArrService.SONARR)!!
        assertEquals("Andor · S2 E3", episode.title)
        assertEquals(.5f, episode.progress)
        assertNull(parseQueueItem(jsonObject("""{"id":3,"size":0,"sizeleft":0}"""), ArrService.RADARR)?.progress)
        assertEquals(1f, parseQueueItem(jsonObject("""{"id":3,"size":100,"sizeleft":-10}"""), ArrService.RADARR)?.progress)
        assertNull(parseQueueItem(jsonObject("{}"), ArrService.SONARR))
    }

    @Test
    fun `calendars keep episode identity and each movie release date`() {
        val episode = parseCalendarItem(jsonObject("""{"id":1,"title":"The next episode","series":{"title":"Andor"},"seasonNumber":2,"episodeNumber":4,"airDateUtc":"2026-12-10T20:00:00Z"}"""), ArrService.SONARR)!!
        assertEquals("Andor", episode.title)
        assertEquals("S2 E4 · The next episode", episode.episode)
        assertEquals(listOf("2026-12-10T20:00:00Z"), episode.dates)
        val movie = parseCalendarItem(jsonObject("""{"id":2,"title":"Dune","inCinemas":"2026-12-11T00:00:00Z","digitalRelease":"2026-12-19T00:00:00Z"}"""), ArrService.RADARR)!!
        assertEquals(2, movie.dates.size)
        assertNull(movie.episode)
    }

    @Test
    fun `queue follows pagination and sends credentials only in headers`(): Unit = runTest {
        val server = MockServer(this) { req ->
            assertEquals("/proxy/api/v3/queue", req.url.encodedPath)
            assertEquals("test-key", req.headers["X-Api-Key"])
            assertFalse(req.url.toString().contains("test-key"))
            val id = if (req.url.parameters["page"] == "1") 1 else 2
            json("""{"totalRecords":101,"records":[{"id":$id,"movie":{"title":"Movie $id"}}]}""")
        }
        val rows = ArrClient(server.http, ArrConnection("https://arr.example/proxy", "test-key"), ArrService.RADARR, kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)).queue()
        assertEquals(listOf(1, 2), rows.map { it.id })
        assertEquals(2, server.requests.size)
        server.http.close()
    }

    @Test
    fun `offline queue does not hide calendar or the other service`(): Unit = runTest {
        val secrets = MemorySecretStore()
        val connections = ArrConnections(secrets, "tim")
        for (service in ArrService.entries) connections.put(service, ArrConnection("https://${service.id}.example", "test-key"))
        val server = MockServer(this) { req ->
            when {
                req.url.host == "sonarr.example" && req.url.encodedPath.endsWith("queue") -> json("""{"message":"test-key"}""", status = 503)
                req.url.encodedPath.endsWith("queue") -> json("""{"totalRecords":1,"records":[{"id":1,"movie":{"title":"Dune"},"size":100,"sizeleft":30}]}""")
                req.url.host == "sonarr.example" -> json("""[{"id":2,"series":{"title":"Andor"},"title":"Next","airDateUtc":"2026-12-10T20:00:00Z"}]""")
                else -> json("[]")
            }
        }
        val store = ArrStore(connections, server.http, backgroundScope, kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler), object : Clock { override fun now() = Instant.parse("2026-12-09T00:00:00Z") })
        val state = store.state.first { !it.loading }
        assertNotNull(state.services[0].error)
        assertFalse(state.services[0].error!!.contains("test-key"))
        assertEquals("Andor", state.services[0].calendar.single().title)
        assertEquals(.7f, state.services[1].queue.single().progress)
        assertNull(state.services[1].error)
        store.close()
        server.http.close()
    }

    @Test
    fun `a queue timeout settles with an error and still loads the calendar`(): Unit = runTest {
        val connections = ArrConnections(MemorySecretStore(), "tim")
        connections.put(ArrService.SONARR, ArrConnection("https://sonarr.example", "test-key"))
        val server = MockServer(this) { req ->
            if (req.url.encodedPath.endsWith("queue")) kotlinx.coroutines.delay(31_000)
            json("[]")
        }
        val store = ArrStore(connections, server.http, backgroundScope, kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val state = store.state.first { !it.loading }
        assertNotNull(state.services.first().error)
        assertTrue(server.requests.any { it.url.encodedPath.endsWith("calendar") })
        store.close()
        server.http.close()
    }

    @Test
    fun `calendar keeps only upcoming release dates and sorts movies chronologically`(): Unit = runTest {
        val server = MockServer(this) { req ->
            assertEquals("2026-12-09T00:00:00Z", req.url.parameters["start"])
            assertEquals("2027-01-08T00:00:00Z", req.url.parameters["end"])
            json("""[{"id":1,"title":"Later","inCinemas":"2026-01-01T00:00:00Z","digitalRelease":"2026-12-20T00:00:00Z"},{"id":2,"title":"Sooner","inCinemas":"2026-12-10T00:00:00Z","physicalRelease":"2027-04-01T00:00:00Z"}]""")
        }
        val rows = ArrClient(server.http, ArrConnection("https://radarr.example", "test-key"), ArrService.RADARR, kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)).calendar("2026-12-09T00:00:00Z", "2027-01-08T00:00:00Z")
        assertEquals(listOf("Sooner", "Later"), rows.map { it.title })
        assertEquals(listOf("cinema|2026-12-10T00:00:00Z", "digital|2026-12-20T00:00:00Z"), rows.flatMap { it.dates })
        server.http.close()
    }

    @Test
    fun `redirects strip the api key when the destination changes`(): Unit = runTest {
        val http = PlezyHttpClient.create("test", MockEngine.config {
            dispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler)
            addHandler { request ->
                if (request.url.host == "arr.example") respond("", HttpStatusCode.Found, headersOf("Location", "https://other.example/api/v3/queue"))
                else {
                    assertNull(request.headers["X-Api-Key"])
                    respond("""{"records":[],"totalRecords":0}""", HttpStatusCode.OK)
                }
            }
        })
        assertTrue(ArrClient(http, ArrConnection("https://arr.example", "test-key"), ArrService.SONARR, kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)).queue().isEmpty())
        http.close()
    }
}
