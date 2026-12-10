package com.edde746.plezy.presentation.seerr

import com.edde746.plezy.catalog.CatalogItem
import com.edde746.plezy.catalog.CatalogItemIds
import com.edde746.plezy.catalog.CatalogSourceId
import com.edde746.plezy.model.MediaKind
import com.edde746.plezy.seerr.SeerrDownload
import com.edde746.plezy.seerr.SeerrProduct
import com.edde746.plezy.seerr.SeerrRequestEntry
import com.edde746.plezy.seerr.SeerrRequestStatus
import com.edde746.plezy.strings.T
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fork: the Requests screen's parsing and status lines. */
class SeerrRequestsTest {
    private val dune = CatalogItem(CatalogSourceId.SEERR, MediaKind.MOVIE, "Dune: Part Two", CatalogItemIds(tmdb = 693134), year = 2024)

    @Test
    fun `ready to watch includes arriving episodes and movies but excludes old and undated requests`() {
        val since = kotlin.time.Instant.parse("2026-11-09T00:00:00Z")
        for ((kind, status) in listOf("movie" to 5, "tv" to 4)) {
            val entry = SeerrRequestEntry(1, SeerrRequestStatus.APPROVED, kind, 1, status, availableAt = "2026-12-01T00:00:00Z")
            assertTrue(readyToWatch(entry, SeerrProduct.JELLYSEERR, since))
            kotlin.test.assertFalse(readyToWatch(entry.copy(availableAt = "2026-01-01T00:00:00Z"), SeerrProduct.JELLYSEERR, since))
            kotlin.test.assertFalse(readyToWatch(entry.copy(availableAt = null), SeerrProduct.JELLYSEERR, since))
            kotlin.test.assertFalse(readyToWatch(entry.copy(status = SeerrRequestStatus.DECLINED), SeerrProduct.JELLYSEERR, since))
        }
    }

    @Test
    fun `4k movie and episode progress uses only the requested variant`() {
        for (kind in listOf("movie", "tv")) {
            val entry = SeerrRequestEntry.fromJson(Json.parseToJsonElement("""{"id":1,"type":"$kind","status":2,"is4k":true,"media":{"tmdbId":1,"status":5,"status4k":3,"downloadStatus":[{"size":100,"sizeLeft":0}],"downloadStatus4k":[{"size":1000.0,"sizeLeft":300.0,"timeLeft":"01:00:00"},{"size":1000,"sizeLeft":700}]}}""").jsonObject)!!
            val shown = row(entry, null, SeerrProduct.JELLYSEERR)
            assertEquals(SeerrRequestStage.DOWNLOADING, shown.stage)
            assertEquals(.5f, shown.progress)
        }
    }

    @Test
    fun `a request list entry parses its media downloads and requester`() {
        val json = Json.parseToJsonElement(
            """{"id":7,"status":2,"type":"movie","is4k":false,"createdAt":"2026-12-01T10:00:00.000Z",
            "requestedBy":{"id":1,"displayName":"Tim"},
            "media":{"tmdbId":693134,"status":3,"mediaType":"movie",
              "downloadStatus":[{"title":"Dune.Part.Two.2024","size":1000,"sizeLeft":250,"status":"downloading","timeLeft":"00:12:30","estimatedCompletionTime":"2026-12-01T10:12:30Z"}],
              "downloadStatus4k":[]},
            "seasons":[]}""",
        ).jsonObject
        val entry = SeerrRequestEntry.fromJson(json)!!
        assertEquals(SeerrRequestStatus.APPROVED, entry.status)
        assertEquals(693134, entry.tmdbId)
        assertEquals("Tim", entry.requestedBy)
        assertEquals(1, entry.downloads.size)
        val row = row(entry, dune, SeerrProduct.OVERSEERR)
        assertEquals(SeerrRequestStage.DOWNLOADING, row.stage)
        assertEquals(0.75f, row.progress)
        assertEquals("${T.seerr.requestDownloading} · 75% · ${T.seerr.requestTimeLeft("12 min")}", row.status)
        assertEquals("2024 · ${T.seerr.requestKindMovie} · Tim", row.caption)
    }

    @Test
    fun `stages follow approval and availability`() {
        fun stage(status: SeerrRequestStatus, media: Int?, downloads: List<SeerrDownload> = emptyList()) =
            row(SeerrRequestEntry(1, status, "tv", 1, media, downloads, seasons = listOf(2, 1)), null, SeerrProduct.OVERSEERR).stage
        assertEquals(SeerrRequestStage.WAITING, stage(SeerrRequestStatus.PENDING, 2))
        assertEquals(SeerrRequestStage.DECLINED, stage(SeerrRequestStatus.DECLINED, 2))
        assertEquals(SeerrRequestStage.SEARCHING, stage(SeerrRequestStatus.APPROVED, 3))
        assertEquals(SeerrRequestStage.PARTLY_AVAILABLE, stage(SeerrRequestStatus.APPROVED, 4))
        assertEquals(SeerrRequestStage.AVAILABLE, stage(SeerrRequestStatus.APPROVED, 5))
        assertEquals(SeerrRequestStage.DOWNLOADING, stage(SeerrRequestStatus.APPROVED, 4, listOf(SeerrDownload(size = 10, sizeLeft = 5))))
        val unknown = row(SeerrRequestEntry(1, SeerrRequestStatus.PENDING, "tv", 1, seasons = listOf(2, 1)), null, SeerrProduct.OVERSEERR)
        assertEquals(T.seerr.requestUnknownTitle, unknown.title)
        assertTrue(unknown.caption!!.contains(T.seerr.requestSeasons("1, 2")))
    }

    @Test
    fun `arr time left reads clocks and days`() {
        assertEquals(12, timeLeftMinutes("00:12:30"))
        assertEquals(26 * 60 + 3, timeLeftMinutes("1.02:03:04"))
        assertNull(timeLeftMinutes("soon"))
        assertEquals("12 min", minutesText(12))
        assertEquals("2 h 5 min", minutesText(125))
        assertEquals("1 d 2 h", minutesText(26 * 60 + 3))
        assertNull(downloadProgress(listOf(SeerrDownload(size = 0, sizeLeft = 0))))
    }

    @Test
    fun `a manager approves a waiting request and the list reloads`() = kotlinx.coroutines.test.runTest {
        var status = SeerrRequestStatus.PENDING
        val decided = mutableListOf<Pair<Int, Boolean>>()
        val store = SeerrRequestsStore(
            load = { listOf(SeerrRequestEntry(9, status, "movie", 693134, 2) to dune) },
            product = { SeerrProduct.OVERSEERR },
            parentScope = backgroundScope,
            canManage = { true },
            decideRequest = { id, approve -> decided += id to approve; status = SeerrRequestStatus.APPROVED },
        )
        store.refresh()
        testScheduler.runCurrent()
        val waiting = store.state.value as SeerrRequestsUiState.Rows
        assertTrue(waiting.canManage)
        assertEquals(SeerrRequestStage.WAITING, waiting.rows.single().stage)
        store.decide(waiting.rows.single().key, approve = true)
        testScheduler.runCurrent()
        assertEquals(listOf(9 to true), decided)
        val after = store.state.value as SeerrRequestsUiState.Rows
        assertEquals(SeerrRequestStage.SEARCHING, after.rows.single().stage)
        assertNull(after.deciding)
    }

    @Test
    fun `a user who cannot manage requests cannot decide`() = kotlinx.coroutines.test.runTest {
        val decided = mutableListOf<Int>()
        val store = SeerrRequestsStore(
            load = { listOf(SeerrRequestEntry(9, SeerrRequestStatus.PENDING, "movie", 693134, 2) to dune) },
            product = { SeerrProduct.OVERSEERR },
            parentScope = backgroundScope,
            decideRequest = { id, _ -> decided += id },
        )
        store.refresh()
        testScheduler.runCurrent()
        store.decide("request/9", approve = false)
        testScheduler.runCurrent()
        assertTrue(decided.isEmpty())
    }

    @Test
    fun `the app lock keeps a manager from deciding until the PIN opens it`() = kotlinx.coroutines.test.runTest {
        val decided = mutableListOf<Int>()
        var open = false
        val store = SeerrRequestsStore(
            load = { listOf(SeerrRequestEntry(9, SeerrRequestStatus.PENDING, "movie", 693134, 2) to dune) },
            product = { SeerrProduct.OVERSEERR },
            parentScope = backgroundScope,
            canManage = { true },
            decideRequest = { id, _ -> decided += id },
            authorize = { open },
        )
        store.refresh()
        testScheduler.runCurrent()
        store.decide("request/9", approve = true)
        testScheduler.runCurrent()
        assertTrue(decided.isEmpty())
        assertNull((store.state.value as SeerrRequestsUiState.Rows).deciding)

        open = true
        store.decide("request/9", approve = true)
        testScheduler.runCurrent()
        assertEquals(listOf(9), decided)
    }
}
