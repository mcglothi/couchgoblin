package com.edde746.plezy.plex.tv

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull

class PlexVodProviderTest {
    @Test
    fun `discovers only safe content pivots from the vod provider`() {
        val provider = Json.parseToJsonElement("""{"MediaProvider":{"identifier":"tv.plex.provider.vod","Feature":[{"type":"content","Directory":[{"Pivot":[{"id":"vod.recommended","type":"hub","key":"/hubs/sections/movies","title":"Movies & Shows"},{"id":"vod.categories","type":"list","key":"/library/sections/categories/all","title":"Categories"},{"id":"evil","type":"hub","key":"//evil.test/path","title":"Bad"},{"id":"store","type":"hub","key":"/hubs/sections/store","title":"Rentals","requires":"tvod"}]}]}]}}""").jsonObject
        assertEquals(listOf("vod.recommended", "vod.categories"), assertNotNull(parseVodPivots(provider)).map { it.id })
    }

    @Test
    fun `rejects other providers`() {
        val provider = Json.parseToJsonElement("""{"MediaProvider":{"identifier":"other"}}""").jsonObject
        assertNull(parseVodPivots(provider))
    }
}

// Fork: provider paths must never escape the fixed host, including after URL normalization.
class PlexVodPathSafetyTest {
    @kotlin.test.Test
    fun rejectsEncodedAndTraversalPaths() {
        for (key in listOf("/../private", "/%2f%2fevil.example", "/x/../../private", "/%5cevil.example")) {
            val provider = Json.parseToJsonElement("""{"MediaProvider":{"identifier":"tv.plex.provider.vod","Feature":[{"type":"content","Directory":[{"Pivot":[{"id":"bad","title":"Bad","type":"hub","key":"$key"}]}]}]}}""").jsonObject
            assertEquals(emptyList(), parseVodPivots(provider), key)
        }
    }
}
