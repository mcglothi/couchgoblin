package com.edde746.plezy.model

import com.edde746.plezy.presentation.browse.copyPlaybackOptions
import com.edde746.plezy.playback.session.PlayRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class DuplicateCopiesTest {
    private fun item(id: String, guid: String? = null, kind: MediaKind = MediaKind.MOVIE, raw: String = "{}") = MediaItem(
        id, BackendKind.PLEX, kind, guid = guid, title = "Same title", serverId = "plex-one", serverName = "Living room",
        raw = Json.parseToJsonElement(raw).jsonObject,
        mediaVersions = listOf(MediaVersion("v$id", videoResolution = "4k", videoCodec = "hevc",
            parts = listOf(MediaPart("p", sizeBytes = 2048, streams = listOf(MediaStream("s", MediaStreamKind.VIDEO, hdr = true)))))),
    )
    @Test fun neverMatchesTitlesOrUnknownGuids() {
        assertEquals(3, duplicateCopyGroups(listOf(item("1"), item("2"), item("3", "local://foo"))).size)
    }
    @Test fun guidsIgnoreTitlesAndEditionsButRespectKinds() {
        val a = item("1", "plex://movie/abc")
        val b = item("2", "plex://movie/abc").copy(title = "Localized", editionTitle = "Director's cut", serverId = "plex-two")
        assertEquals(listOf(listOf(a,b)), duplicateCopyGroups(listOf(a,b)))
        assertEquals(2, duplicateCopyGroups(listOf(a, item("3", a.guid, MediaKind.EPISODE))).size)
    }
    @Test fun externalIdBridgesJoinEarlierGroups() {
        val a = item("1", raw = """{"Guid":[{"id":"imdb://tt123"}]}""")
        val b = item("2", raw = """{"Guid":[{"id":"tmdb://42"}]}""")
        val bridge = item("3", raw = """{"Guid":[{"id":"imdb://tt123"},{"id":"tmdb://42"}]}""")
        assertEquals(1, duplicateCopyGroups(listOf(a,b,bridge)).size)
    }
    @Test fun toggleAndProfileClearRetainOriginals() {
        val index = DuplicateCopies()
        val a = item("1", "imdb://tt123"); val b = item("2", a.guid)
        assertEquals(1, index.merge(listOf(a,b)).size)
        assertEquals(2, index.copiesOf(a).size)
        assertEquals(listOf(a,b), index.merge(listOf(a,b), false))
        index.clear()
        assertEquals(listOf(a), index.copiesOf(a))
    }
    @Test fun pickerPreservesServerAndVersionAndRejectsTitleOnlyMatches() {
        val a = item("1", "plex://movie/abc")
        val b = item("2", a.guid).copy(serverId = "plex-two", mediaVersions = listOf(MediaVersion("1080", videoResolution = "1080"), MediaVersion("4k", videoResolution = "4k")))
        val options = copyPlaybackOptions(a, listOf(b, item("wrong")))
        assertEquals(3, options.size)
        val request = options[2].request(PlayRequest.Item(ServerId("plex-one"), a.id, startPosition = kotlin.time.Duration.ZERO))
        assertEquals("plex-two", request.serverId.value)
        assertEquals("2", request.itemId)
        assertEquals(1, request.mediaIndex)
        assertTrue(request.strictMediaSelection)
        assertTrue(options.first().label.contains("HDR"))
        assertTrue(options.first().label.contains("Living room"))
    }
}
