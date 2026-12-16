package com.edde746.plezy.plex.tv

import com.edde746.plezy.playback.resolve.FakeHttp
import com.edde746.plezy.playback.session.PlayRequest
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fork: unit tests for Widevine DRM parsing, stream resolution, key-only logging, and routing.
class PlexVodDrmTest {
    private val movie = """{"ratingKey":"m1","type":"movie","title":"Free Movie"}"""

    @Test
    fun preservesDrmWhenDecisionAddsIdsMissingFromMetadata() {
        val original = Json.parseToJsonElement("""{"Media":[{"drm":"widevine","protocol":"dash","Part":[{"licenseUrl":"https://license.example/wv"}]}]}""").jsonObject
        val decided = Json.parseToJsonElement("""{"Media":[{"id":"new","Part":[{"id":"new-part","key":"https://cdn.example/m.mpd"}]}]}""").jsonObject
        val stream = assertNotNull(parseVodPart(inheritVodMetadata(decided, original), allowDrm = true))
        assertNotNull(stream.drm)
        assertEquals("https://license.example/wv", stream.drm.licenseUrl)
    }

    @Test
    fun keepsDrmMetadataWhenDecisionOnlyReturnsTheSelectedManifest() = runTest {
        val http = FakeHttp(this) { request ->
            val body = if (request.url.encodedPath.endsWith("decision")) {
                // A failed direct-play candidate does not negate the accepted overall stream decision.
                """{"generalDecisionCode":1000,"directPlayDecisionCode":3000,"Metadata":[{"Media":[{"id":"dash","Part":[{"id":"p","key":"https://cdn.example/decided.mpd"}]}]}]}"""
            } else {
                """{"Metadata":[{"ratingKey":"m1","type":"movie","Media":[{"id":"hls","protocol":"hls","drm":"fairplay","Part":[{"key":"/library/parts/1-hls.m3u8"}]},{"id":"dash","protocol":"dash","Part":[{"id":"p","key":"/library/parts/1-dash.mpd","licenseUrl":"/library/parts/1-dash/license","Stream":[{"drm":"widevine"}]}]}]}]}"""
            }
            respond("""{"MediaContainer":$body}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
        val stream = assertNotNull(client.resolveVodStream("m1", supportsWidevine = true))
        // Fork: metadata that already names a playable Widevine part wins; the live provider's decision endpoint 404s.
        assertTrue(stream.url.startsWith("https://vod.provider.plex.tv/library/parts/1-dash.mpd"), stream.url)
        assertEquals("https://vod.provider.plex.tv/library/parts/1-dash/license", assertNotNull(stream.drm).licenseUrl)
        http.client.close()
    }

    @Test
    fun parsesSchemeMapAndRejectsProtectedHlsForDashOnlyPlayer() {
        val drm = """"drm":{"com.widevine.alpha":{"serverURL":"https://license.example/wv","headers":{"X-License":"fixture","Bad":"line\r\nbreak"}}}"""
        val dash = Json.parseToJsonElement("""{"Media":[{"protocol":"dash","Part":[{"key":"https://cdn.example/m.mpd",$drm}]}]}""").jsonObject
        val parsed = assertNotNull(parseVodPart(dash, allowDrm = true))
        assertEquals("https://license.example/wv", parsed.drm?.licenseUrl)
        assertEquals(mapOf("X-License" to "fixture"), parsed.drm?.headers)
        val hls = Json.parseToJsonElement("""{"Media":[{"protocol":"hls","Part":[{"key":"https://cdn.example/m.m3u8",$drm}]}]}""").jsonObject
        assertNull(parseVodPart(hls, allowDrm = true))
    }

    @Test
    fun nestedLicenseObjectAndSignedProviderPathsRemainUsable() {
        val metadata = Json.parseToJsonElement(
            """{"Media":[{"protocol":"dash","Part":[{"key":"/library/parts/1-dash.mpd?sig=a%2Fb","drm":{"type":"widevine","license":{"url":"/library/parts/1-dash/license?sig=a%2Fb","headers":{"X-License":"fixture"}}}}]}]}""",
        ).jsonObject
        val parsed = assertNotNull(parseVodPart(metadata, allowDrm = true))
        assertEquals("https://vod.provider.plex.tv/library/parts/1-dash.mpd?sig=a%2Fb", parsed.url)
        assertEquals("https://vod.provider.plex.tv/library/parts/1-dash/license?sig=a%2Fb", parsed.drm?.licenseUrl)
        assertEquals(mapOf("X-License" to "fixture"), parsed.drm?.headers)
        assertFalse(parsed.toString().contains("sig="))
    }

    @Test
    fun providerDashAuthenticatesManifestAndLicenseButOtherPlatformsRejectDrm() = runTest {
        val http = FakeHttp(this) { request ->
            val metadata = if (request.url.encodedPath.endsWith("decision")) {
                """{"Media":[{"protocol":"dash","drm":"widevine","Part":[{"key":"/library/parts/1-dash.mpd"}]}]}"""
            } else movie
            respond("""{"MediaContainer":{"Metadata":[$metadata]}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
        val stream = assertNotNull(client.resolveVodStream("m1", supportsWidevine = true))
        assertEquals("fixture-token", io.ktor.http.Url(stream.url).parameters["X-Plex-Token"])
        assertNull(stream.headers["X-Plex-Token"])
        val drm = assertNotNull(stream.drm)
        assertEquals("https://vod.provider.plex.tv/library/parts/1-dash/license", drm.licenseUrl)
        assertEquals("fixture-token", drm.headers["X-Plex-Token"])
        assertEquals("widevine", drm.headers["X-Plex-Drm"], "the license server answers 400 Missing DRM without it")
        assertNull(client.resolveVodStream("m1", supportsWidevine = false))
        http.client.close()
    }

    @Test
    fun httpRejectionOfDashFallsBackToClearHls() = runTest {
        val protocols = mutableListOf<String?>()
        val http = FakeHttp(this) { request ->
            if (request.url.encodedPath.endsWith("decision")) {
                protocols += request.url.parameters["protocol"]
                if (request.url.parameters["protocol"] == "dash") respond("{}", HttpStatusCode.BadRequest)
                else respond("""{"MediaContainer":{"Metadata":[{"Media":[{"Part":[{"key":"https://cdn.example/clear.m3u8"}]}]}]}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else respond("""{"MediaContainer":{"Metadata":[$movie]}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
        val stream = assertNotNull(client.resolveVodStream("m1", supportsWidevine = true))
        assertEquals(listOf<String?>("dash", "hls"), protocols)
        assertEquals("https://cdn.example/clear.m3u8", stream.url)
        assertNull(stream.drm)
        http.client.close()
    }

    @Test
    fun parsesPartLevelWidevineDashAndLicenseUrl() {
        val metadata = Json.parseToJsonElement(
            """
            {
              "Media": [
                {
                  "protocol": "dash",
                  "drm": true,
                  "Part": [
                    {
                      "key": "https://cdn.example/stream.mpd",
                      "drmType": "widevine",
                      "licenseUrl": "https://lic.example/widevine",
                      "licenseHeaders": {"X-Custom-Auth": "opaque-value"}
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        // Disallowed on non-Android platforms.
        assertNull(parseVodPart(metadata, allowDrm = false))

        val parsed = assertNotNull(parseVodPart(metadata, allowDrm = true))
        assertEquals("https://cdn.example/stream.mpd", parsed.url)
        val drm = assertNotNull(parsed.drm)
        assertEquals("https://lic.example/widevine", drm.licenseUrl)
        assertEquals(mapOf("X-Custom-Auth" to "opaque-value"), drm.headers)
    }

    @Test
    fun parsesNestedDrmArrayAndSkipsFairPlayToPickWidevine() {
        val metadata = Json.parseToJsonElement(
            """
            {
              "Media": [
                {
                  "protocol": "hls",
                  "drm": "fairplay",
                  "Part": [
                    {
                      "key": "https://cdn.example/fairplay.m3u8",
                      "licenseUrl": "https://lic.example/fairplay"
                    }
                  ]
                },
                {
                  "protocol": "dash",
                  "drm": true,
                  "Part": [
                    {
                      "key": "/library/parts/99-dash.mpd?foo=1",
                      "Drm": [
                        {"keySystem": "com.microsoft.playready", "licenseUrl": "https://lic.example/playready"},
                        {
                          "keySystem": "com.widevine.alpha",
                          "licenseUrl": "/library/parts/99-dash/license?foo=1",
                          "headers": {"x-dt-custom-data": "payload"}
                        }
                      ]
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val parsed = assertNotNull(parseVodPart(metadata, allowDrm = true))
        assertEquals("https://vod.provider.plex.tv/library/parts/99-dash.mpd?foo=1", parsed.url)
        val drm = assertNotNull(parsed.drm)
        assertEquals("https://vod.provider.plex.tv/library/parts/99-dash/license?foo=1", drm.licenseUrl)
        assertEquals(mapOf("x-dt-custom-data" to "payload"), drm.headers)
    }

    @Test
    fun derivesPlexVodDashLicenseWhenExplicitLicenseOmittedOnVodHost() {
        val metadata = Json.parseToJsonElement(
            """
            {
              "Media": [
                {
                  "protocol": "dash",
                  "drm": true,
                  "Part": [
                    {
                      "key": "/library/parts/42-dash.mpd?X-Plex-Session-Id=abc"
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val parsed = assertNotNull(parseVodPart(metadata, allowDrm = true))
        assertEquals("https://vod.provider.plex.tv/library/parts/42-dash.mpd?X-Plex-Session-Id=abc", parsed.url)
        assertEquals(
            "https://vod.provider.plex.tv/library/parts/42-dash/license?X-Plex-Session-Id=abc",
            assertNotNull(parsed.drm).licenseUrl,
        )
    }

    @Test
    fun parsesStreamsArrayShape() {
        // Plex's draft AVOD bundle shape: https://catalogs-docs.plex.tv/avod-direct-playback-partner-guide/#response
        val container = Json.parseToJsonElement(
            """
            {
              "drmEnabled": true,
              "streams": [
                {
                  "protocol": "hls",
                  "drm": "fairplay",
                  "manifestURL": "https://vod.provider.plex.tv/library/parts/7-hls.m3u8",
                  "licenseURL": "https://vod.provider.plex.tv/library/parts/7-hls/license"
                },
                {
                  "protocol": "dash",
                  "drm": "widevine",
                  "manifestURL": "https://vod.provider.plex.tv/library/parts/7-dash.mpd",
                  "licenseURL": "https://vod.provider.plex.tv/library/parts/7-dash/license"
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val parsed = assertNotNull(parseVodPart(JsonObject(emptyMap()), container = container, allowDrm = true))
        assertEquals("https://vod.provider.plex.tv/library/parts/7-dash.mpd", parsed.url)
        assertEquals("https://vod.provider.plex.tv/library/parts/7-dash/license", assertNotNull(parsed.drm).licenseUrl)
    }

    @Test
    fun rejectsUnsafeLicenseUrlsAndForeignEncryptedPartsWithoutLicense() {
        for (json in listOf(
            """{"Media":[{"drm":"widevine","Part":[{"key":"https://cdn.example/encrypted.mpd"}]}]}""",
            """{"Media":[{"drm":"widevine","Part":[{"key":"https://cdn.example/a.mpd","licenseUrl":"http://insecure.example/lic"}]}]}""",
            """{"Media":[{"drm":"widevine","Part":[{"key":"https://cdn.example/a.mpd","licenseUrl":"//evil.example/lic"}]}]}""",
            """{"Media":[{"drm":"widevine","Part":[{"key":"https://cdn.example/a.mpd","licenseUrl":"/../escape"}]}]}""",
        )) {
            assertNull(parseVodPart(Json.parseToJsonElement(json).jsonObject, allowDrm = true), json)
        }
    }

    @Test
    fun prefersClearStreamWhenBothClearAndDrmPartsExist() {
        val metadata = Json.parseToJsonElement(
            """
            {
              "Media": [
                {
                  "protocol": "dash",
                  "drm": "widevine",
                  "Part": [{"key": "https://cdn.example/drm.mpd", "licenseUrl": "https://lic.example/wv"}]
                },
                {
                  "protocol": "hls",
                  "Part": [{"key": "https://cdn.example/clear.m3u8"}]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val parsed = assertNotNull(parseVodPart(metadata, allowDrm = true))
        assertEquals("https://cdn.example/clear.m3u8", parsed.url)
        assertNull(parsed.drm)
    }

    @Test
    fun summarizeVodJsonKeysLogsStructureWithoutValuesOrTokens() {
        val payload = Json.parseToJsonElement(
            """
            {
              "generalDecisionCode": 1000,
              "Metadata": [
                {
                  "ratingKey": "secret-rating",
                  "Media": [
                    {
                      "drm": true,
                      "Part": [
                        {"key": "https://cdn.example/m.mpd?X-Plex-Token=TOPSECRET", "licenseUrl": "https://lic.example?auth=SECRET2"}
                      ]
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        val summary = summarizeVodJsonKeys(payload)
        assertTrue(summary.contains("generalDecisionCode"), summary)
        assertTrue(summary.contains("Metadata"), summary)
        assertTrue(summary.contains("licenseUrl"), summary)
        assertFalse(summary.contains("TOPSECRET"), summary)
        assertFalse(summary.contains("SECRET2"), summary)
        assertFalse(summary.contains("cdn.example"), summary)
    }

    @Test
    fun resolveVodStreamWithWidevineSendsDashAndDrmHeaderAndScopesTokens() = runTest {
        val seenProtocols = mutableListOf<String?>()
        val seenDrmHeaders = mutableListOf<String?>()
        val http = FakeHttp(this) { request ->
            if (request.url.encodedPath.endsWith("decision")) {
                seenProtocols += request.url.parameters["protocol"]
                seenDrmHeaders += request.headers["X-Plex-Drm"]
                respond(
                    """
                    {
                      "MediaContainer": {
                        "Metadata": [
                          {
                            "Media": [
                              {
                                "protocol": "dash",
                                "drm": "widevine",
                                "Part": [
                                  {
                                    "key": "https://cdn.example/protected.mpd?sig=1",
                                    "licenseUrl": "/library/parts/55-dash/license"
                                  }
                                ]
                              }
                            ]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            } else {
                respond("""{"MediaContainer":{"Metadata":[$movie]}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })

        val stream = assertNotNull(client.resolveVodStream("m1", supportsWidevine = true))
        assertEquals(listOf<String?>("dash"), seenProtocols)
        assertEquals(listOf<String?>("widevine:video"), seenDrmHeaders)
        assertEquals("https://cdn.example/protected.mpd?sig=1", stream.url)
        // Token must stay off the third-party CDN manifest headers.
        assertTrue(stream.headers.isEmpty())
        val drm = assertNotNull(stream.drm)
        assertEquals("https://vod.provider.plex.tv/library/parts/55-dash/license", drm.licenseUrl)
        // Plex VOD license endpoint receives account headers.
        assertEquals("fixture-token", drm.headers["X-Plex-Token"])
        assertEquals("fixture-client", drm.headers["X-Plex-Client-Identifier"])
        assertFalse(stream.toString().contains("fixture-token"))
        assertFalse(drm.toString().contains("fixture-token"))
        http.client.close()
    }

    @Test
    fun resolveVodStreamWithWidevineKeepsTokenOffExternalLicenseServerAndFallsBackToClearHls() = runTest {
        // Case 1: External license server does not receive X-Plex-Token.
        val httpExt = FakeHttp(this) { request ->
            val body = if (request.url.encodedPath.endsWith("decision")) {
                """{"MediaContainer":{"Metadata":[{"Media":[{"protocol":"dash","drm":true,"Part":[{"key":"https://cdn.example/a.mpd","licenseUrl":"https://lic.partner.example/wv","licenseHeaders":{"X-Partner":"ok"}}]}]}]}}"""
            } else {
                """{"MediaContainer":{"Metadata":[$movie]}}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val extClient = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), httpExt.client, { "en" })
        val extStream = assertNotNull(extClient.resolveVodStream("m1", supportsWidevine = true))
        val extDrm = assertNotNull(extStream.drm)
        assertEquals(mapOf("X-Partner" to "ok"), extDrm.headers)
        assertNull(extDrm.headers["X-Plex-Token"])
        httpExt.client.close()

        // Case 2: DASH decision rejected -> falls back to clear HLS.
        val protocols = mutableListOf<String?>()
        val httpFallback = FakeHttp(this) { request ->
            val body = if (request.url.encodedPath.endsWith("decision")) {
                val proto = request.url.parameters["protocol"]
                protocols += proto
                if (proto == "dash") {
                    """{"MediaContainer":{"generalDecisionCode":2000}}"""
                } else {
                    """{"MediaContainer":{"Metadata":[{"Media":[{"Part":[{"key":"https://cdn.example/clear.m3u8"}]}]}]}}"""
                }
            } else {
                """{"MediaContainer":{"Metadata":[$movie]}}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val fbClient = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), httpFallback.client, { "en" })
        val clearStream = assertNotNull(fbClient.resolveVodStream("m1", supportsWidevine = true))
        assertEquals(listOf<String?>("dash", "hls"), protocols)
        assertEquals("https://cdn.example/clear.m3u8", clearStream.url)
        assertNull(clearStream.drm)
        httpFallback.client.close()
    }

    @Test
    fun routeVodStreamRoutesDrmToExoAndClearToNormalPlayer() {
        val clearCalls = mutableListOf<PlayRequest.Url>()
        val drmCalls = mutableListOf<Pair<PlexVodStream, String?>>()

        val clearStream = PlexVodStream("https://cdn.example/clear.m3u8", emptyMap())
        val clearResult = routeVodStream(
            stream = clearStream,
            title = "Clear Movie",
            playClear = { clearCalls += it },
            playDrm = { s, t -> drmCalls += s to t; true },
        )
        assertTrue(clearResult)
        assertEquals(1, clearCalls.size)
        assertEquals("https://cdn.example/clear.m3u8", clearCalls.single().url)
        assertEquals("Clear Movie", clearCalls.single().title)
        assertTrue(drmCalls.isEmpty())

        clearCalls.clear()
        val drmStream = PlexVodStream(
            url = "https://cdn.example/drm.mpd",
            headers = emptyMap(),
            drm = PlexVodDrm("https://vod.provider.plex.tv/library/parts/1-dash/license"),
        )
        val drmResult = routeVodStream(
            stream = drmStream,
            title = "Protected Movie",
            playClear = { clearCalls += it },
            playDrm = { s, t -> drmCalls += s to t; true },
        )
        assertTrue(drmResult)
        assertTrue(clearCalls.isEmpty())
        assertEquals(listOf<Pair<PlexVodStream, String?>>(drmStream to "Protected Movie"), drmCalls)

        // Unsupported platform returns false from playDrm -> caller displays unavailable message.
        val unsupportedResult = routeVodStream(
            stream = drmStream,
            title = "Protected Movie",
            playClear = { clearCalls += it },
            playDrm = { _, _ -> false },
        )
        assertFalse(unsupportedResult)
        assertTrue(clearCalls.isEmpty())

        // Null stream returns false without launching either player.
        assertFalse(
            routeVodStream(
                stream = null,
                title = "Missing",
                playClear = { clearCalls += it },
                playDrm = { _, _ -> true },
            ),
        )
    }

    // Fork: response shapes recorded live from vod.provider.plex.tv on 2026-12-15 (ids shortened); the provider's
    // decision endpoint answered 404 for every free title, so resolution must not depend on it.
    private val clearTitle = """{"ratingKey":"c1","type":"movie","title":"Clear","Media":[
        {"protocol":"hls","drm":false,"container":"mp4","Part":[{"id":"6ae1","key":"/library/parts/6ae1-hls.m3u8","container":"mp4"}]},
        {"protocol":"dash","drm":false,"container":"mp4","Part":[{"id":"6ae1","key":"/library/parts/6ae1-dash.mpd","container":"mp4"}]}]}"""
    private val widevineTitle = """{"ratingKey":"d1","type":"movie","title":"Protected","Media":[
        {"protocol":"hls","drm":true,"container":"mp4","Part":[{"id":"65e6","key":"/library/parts/65e6-hls.m3u8","drm":"fairplay","certificate":"https://vod.provider.plex.tv/fairplay/cert","license":"/library/parts/65e6-hls/license"}]},
        {"protocol":"dash","drm":true,"container":"mp4","Part":[{"id":"65e6","key":"/library/parts/65e6-dash.mpd","drm":"widevine","license":"/library/parts/65e6-dash/license"}]}]}"""

    private fun liveShapeClient(scope: kotlinx.coroutines.test.TestScope, decisions: MutableList<String>) = FakeHttp(scope) { request ->
        if (request.url.encodedPath.endsWith("decision")) {
            decisions += request.url.encodedPath
            respond("{}", HttpStatusCode.NotFound)
        } else {
            val body = if (request.url.encodedPath.endsWith("/d1")) widevineTitle else clearTitle
            respond("""{"MediaContainer":{"Metadata":[$body]}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
    }

    @Test
    fun liveShapedClearTitlePlaysItsHlsWithoutADecision() = runTest {
        val decisions = mutableListOf<String>()
        val http = liveShapeClient(this, decisions)
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
        val stream = assertNotNull(client.resolveVodStream("c1", supportsWidevine = true))
        assertTrue(stream.url.startsWith("https://vod.provider.plex.tv/library/parts/6ae1-hls.m3u8"), stream.url)
        assertNull(stream.drm)
        assertTrue(decisions.isEmpty())
        http.client.close()
    }

    @Test
    fun liveShapedWidevineTitlePlaysItsDashWithThePartLicense() = runTest {
        val decisions = mutableListOf<String>()
        val http = liveShapeClient(this, decisions)
        val client = PlexDiscoverClient(PlexDiscoverSession("fixture-token", "fixture-client"), http.client, { "en" })
        val stream = assertNotNull(client.resolveVodStream("d1", supportsWidevine = true))
        assertTrue(stream.url.startsWith("https://vod.provider.plex.tv/library/parts/65e6-dash.mpd"), stream.url)
        val drm = assertNotNull(stream.drm)
        assertEquals("https://vod.provider.plex.tv/library/parts/65e6-dash/license", drm.licenseUrl)
        assertTrue(decisions.isEmpty())
        // Without Widevine (other platforms) a protected title has nothing playable and the 404 decision is not an error.
        assertNull(client.resolveVodStream("d1", supportsWidevine = false))
        http.client.close()
    }
}
