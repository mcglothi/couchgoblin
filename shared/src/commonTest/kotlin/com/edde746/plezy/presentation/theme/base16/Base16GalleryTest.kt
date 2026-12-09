package com.edde746.plezy.presentation.theme.base16

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

/** Fork: Conditional refresh, offline reuse, bad input and immutable tree revision URLs. */
class Base16GalleryTest {
    @Test
    fun refreshCachesExtrasAndRevalidatesWithEtag(): Unit = runTest {
        val directory = Path(SystemTemporaryDirectory, "plezy-base16-${Random.nextLong().toULong()}")
        var now = 1_790_000_000_000L
        val clock = object : Clock { override fun now() = Instant.fromEpochMilliseconds(now) }
        val installed = MutableStateFlow<List<Base16Scheme>>(emptyList())
        var requests = 0
        var notModified = false
        val sha = "a".repeat(40)
        val http = HttpClient(MockEngine { request ->
            requests++
            if (request.url.toString() == Base16Gallery.TREE_URL) {
                if (notModified) {
                    assertEquals("v1", request.headers[HttpHeaders.IfNoneMatch])
                    respond("", HttpStatusCode.NotModified)
                } else respond("""{"sha":"$sha","truncated":false,"tree":[{"path":"base16/new-nord.yaml","type":"blob"}]}""",
                    HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "v1"))
            } else {
                assertEquals("https://raw.githubusercontent.com/tinted-theming/schemes/$sha/base16/new-nord.yaml", request.url.toString())
                respond(Base16Test.nord)
            }
        })
        try {
            val gallery = Base16Gallery(http, directory.toString(), installed, backgroundScope, clock)
            assertTrue(gallery.refresh())
            assertEquals(2, requests)
            assertTrue(gallery.catalog.value.any { it.id == "new-nord" })
            assertEquals(now, gallery.lastRefreshed.value)
            assertTrue(gallery.refresh())
            assertEquals(2, requests)
            val restored = Base16Gallery(http, directory.toString(), installed, backgroundScope, clock)
            assertTrue(restored.refresh())
            assertEquals(2, requests)
            assertEquals(gallery.catalog.value, restored.catalog.value)
            now += 86_400_001
            notModified = true
            assertTrue(gallery.refresh())
            assertEquals(3, requests)
            assertEquals(now, gallery.lastRefreshed.value)
        } finally {
            http.close()
            if (SystemFileSystem.exists(directory)) {
                SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it) }
                SystemFileSystem.delete(directory)
            }
        }
    }

    /** Fork: One invalid new scheme cannot hide the valid extras or discard offline palettes. */
    @Test
    fun aBadExtraKeepsValidSchemesAndIsRetried(): Unit = runTest {
        val directory = Path(SystemTemporaryDirectory, "goblin-base16-partial-${Random.nextLong().toULong()}")
        var treeRequests = 0
        val sha = "b".repeat(40)
        val http = HttpClient(MockEngine { request ->
            when {
                request.url.toString() == Base16Gallery.TREE_URL -> {
                    treeRequests++
                    assertEquals(null, request.headers[HttpHeaders.IfNoneMatch])
                    respond("""{"sha":"$sha","truncated":false,"tree":[{"path":"base16/new-nord.yaml","type":"blob"},{"path":"base16/invalid.yaml","type":"blob"}]}""",
                        HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "incomplete"))
                }
                request.url.encodedPath.endsWith("invalid.yaml") -> respond("invalid yaml")
                else -> respond(Base16Test.nord)
            }
        })
        try {
            val gallery = Base16Gallery(http, directory.toString(), MutableStateFlow(emptyList()), backgroundScope)
            assertFalse(gallery.refresh())
            assertTrue(gallery.catalog.value.any { it.id == "new-nord" })
            assertTrue(gallery.catalog.value.any { it.id == "plezy-amber" })
            assertEquals(null, gallery.lastRefreshed.value)
            assertFalse(gallery.refresh(force = true))
            assertEquals(2, treeRequests)
        } finally {
            http.close()
            if (SystemFileSystem.exists(directory)) {
                SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it) }
                SystemFileSystem.delete(directory)
            }
        }
    }

    @Test
    fun badTreesAndOversizedResponsesKeepOfflineCatalog(): Unit = runTest {
        for (body in listOf("garbage", " ".repeat(2 * 1024 * 1024),
            """{"sha":"${"a".repeat(40)}","truncated":true,"tree":[]}""")) {
            val directory = Path(SystemTemporaryDirectory, "plezy-base16-bad-${Random.nextLong().toULong()}")
            val http = HttpClient(MockEngine { respond(body) })
            try {
                val gallery = Base16Gallery(http, directory.toString(), MutableStateFlow(emptyList()), backgroundScope)
                assertFalse(gallery.refresh())
                assertEquals(Base16Bundled.schemes.size, gallery.catalog.value.size)
                assertEquals(null, gallery.lastRefreshed.value)
            } finally {
                http.close()
                if (SystemFileSystem.exists(directory)) {
                    SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it) }
                    SystemFileSystem.delete(directory)
                }
            }
        }
    }
}
