package com.edde746.plezy.app

import com.edde746.plezy.data.connections.ConnectionStore
import com.edde746.plezy.data.connections.StoredConnection
import com.edde746.plezy.jellyfin.FakeResponse
import com.edde746.plezy.jellyfin.JellyfinTestServer
import com.edde746.plezy.model.ServerId
import com.edde746.plezy.playback.session.PlayRequest
import com.edde746.plezy.presentation.navigation.Route
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileConnection
import com.edde746.plezy.profiles.ProfileConnectionRegistry
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.profiles.computePinHash
import com.edde746.plezy.secrets.MemorySecretStore
import com.edde746.plezy.settings.AppSettings
import com.edde746.plezy.testmain.MainSwitch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** Fork: tests the `POST /handoff` receiving endpoint on `AppControl` + `AppSession`. */
class ControlHandoffTest {
    private fun jellyfinServer() = JellyfinTestServer(
        handler = { request ->
            when (request.path) {
                "/Users/user-1", "/Users/Me" -> FakeResponse(200, """{"Id":"user-1","Name":"edde","Policy":{"IsAdministrator":false}}""")
                "/UserViews" -> FakeResponse(
                    200,
                    """{"Items":[{"Id":"lib-movies","Name":"Movies","CollectionType":"movies","Type":"CollectionFolder"}]}""",
                )
                "/Items/movie-1", "/Users/user-1/Items/movie-1" -> FakeResponse(
                    200,
                    """{"Id":"movie-1","Name":"Dune","Type":"Movie","ParentId":"lib-movies","RunTimeTicks":90000000000,"MediaSources":$SOURCES}""",
                )
                "/Items/movie-1/Ancestors", "/Users/user-1/Items/movie-1/Ancestors" -> FakeResponse(
                    200,
                    """[{"Id":"lib-movies","Name":"Movies","Type":"CollectionFolder"}]""",
                )
                "/Items/show-1", "/Users/user-1/Items/show-1" -> FakeResponse(
                    200,
                    """{"Id":"show-1","Name":"Silo","Type":"Series","ParentId":"lib-movies"}""",
                )
                "/Items/missing-99", "/Users/user-1/Items/missing-99" -> FakeResponse(404)
                "/Items/movie-1/PlaybackInfo" -> FakeResponse(
                    200,
                    """{"PlaySessionId":"play-1","MediaSources":$SOURCES}""",
                )
                "/Sessions/Playing", "/Sessions/Playing/Progress", "/Sessions/Playing/Stopped" -> FakeResponse(204, "")
                else -> FakeResponse(404)
            }
        },
    )

    private suspend fun TestScope.targetApp(
        lockLibrary: Boolean = false,
    ): Triple<AppSession, AppControl, FakeAppPlatform> {
        val server = jellyfinServer()
        val connection = server.connection()
        val data = testData()
        val secrets = MemorySecretStore()
        ConnectionStore(data, secrets).upsert(
            StoredConnection(connection.id, connection.kind, connection.toConfigJson(), connection.createdAt),
        )
        data.profiles.upsert(LocalProfile(id = "owner", displayName = "Owner", createdAt = 0))
        ProfileConnectionRegistry(data, secrets).upsert(
            ProfileConnection(profileId = "owner", connectionId = connection.id, userIdentifier = "user-1"),
            makeDefault = true,
        )
        ProfileIdentity(data).setActiveProfileId("owner")
        if (lockLibrary) {
            data.deviceSettings.set(AppSettings.libraryLockAppPin, true)
            data.deviceSettings.set(AppSettings.libraryLocks, listOf("machine-1:lib-movies"))
            secrets.put("app_lock.pin_hash", computePinHash("2468").encodeToByteArray())
        }
        val platform = FakeAppPlatform()
        val app = AppSession(testGraph(data, http = server.http, secrets = secrets), platform)
        app.servers.libraries.state.first { it.hasLoaded }
        return Triple(app, AppControl(app), platform)
    }

    @Test
    fun handoffValidatesPayloadAndRefusesUnknownServerOrMissingItem(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val (app, control, _) = targetApp()
        try {
            assertEquals(400, control.call("POST", "/handoff", """{}""").status)
            assertEquals(400, control.call("POST", "/handoff", """{"serverId":"machine-1"}""").status)
            assertEquals(400, control.call("POST", "/handoff", """{"serverId":"machine-1","ratingKey":"movie-1","positionMs":-5}""").status)
            assertEquals(400, control.call("POST", "/handoff", """{"serverId":"machine-1","ratingKey":"movie-1","positionMs":"bad"}""").status)

            val noServer = control.call("POST", "/handoff", """{"serverId":"other-server","ratingKey":"movie-1","positionMs":60000}""")
            assertEquals(403, noServer.status)
            assertEquals(HandoffControl.CODE_NO_SERVER_ACCESS, responseJson(noServer.body)["code"]!!.jsonPrimitive.content)
            assertNull(app.player.value)

            val missing = control.call("POST", "/handoff", """{"serverId":"machine-1","ratingKey":"missing-99","positionMs":60000}""")
            assertEquals(404, missing.status)
            assertEquals(HandoffControl.CODE_ITEM_NOT_FOUND, responseJson(missing.body)["code"]!!.jsonPrimitive.content)
            assertNull(app.player.value)

            val nonVideo = control.call("POST", "/handoff", """{"serverId":"machine-1","ratingKey":"show-1","positionMs":0}""")
            assertEquals(400, nonVideo.status)
            assertNull(app.player.value)
        } finally {
            app.close()
            MainSwitch.reset()
        }
    }

    @Test
    fun handoffResolvesItemOnTargetServerAndStartsPlaybackAtPosition(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val (app, control, platform) = targetApp()
        try {
            val response = control.call("POST", "/handoff", """{"serverId":"machine-1","ratingKey":"movie-1","positionMs":125000}""")
            assertEquals(200, response.status, response.body)
            val json = responseJson(response.body)
            assertEquals("true", json["accepted"]!!.jsonPrimitive.content)
            assertEquals("Dune", json["title"]!!.jsonPrimitive.content)
            assertEquals("125000", json["positionMs"]!!.jsonPrimitive.content)

            runCurrent()
            val active = assertNotNull(app.player.value, "target should open playback")
            val request = active.request as PlayRequest.Item
            assertEquals(ServerId("machine-1"), request.serverId)
            assertEquals("movie-1", request.itemId)
            assertEquals(125_000.milliseconds, request.startPosition)
            assertTrue(Route.Player in app.navigator.backStack.value)

            // A second handoff for the same item already open seeks to the new position and resumes.
            val engine = platform.playbacks.single().scripted
            assertEquals(125.0, engine.loads.single().startSeconds)
            engine.open(duration = 900.0)
            engine.setPaused(true)
            runCurrent()
            val second = control.call("POST", "/handoff", """{"serverId":"machine-1","ratingKey":"movie-1","positionMs":310000}""")
            assertEquals(200, second.status, second.body)
            runCurrent()
            assertEquals(1, platform.playbacks.size, "reuses active playback of the same item")
            assertEquals(310.0, engine.state.positionSeconds)
            assertEquals(false, engine.pauses.lastOrNull())
        } finally {
            app.close()
            MainSwitch.reset()
        }
    }

    @Test
    fun handoffRespectsLockedLibraries(): Unit = runTest {
        MainSwitch.use(StandardTestDispatcher(testScheduler))
        val (app, control, _) = targetApp(lockLibrary = true)
        try {
            val denied = control.call("POST", "/handoff", """{"serverId":"machine-1","ratingKey":"movie-1","positionMs":30000}""")
            assertEquals(403, denied.status, denied.body)
            assertEquals(HandoffControl.CODE_LIBRARY_LOCKED, responseJson(denied.body)["code"]!!.jsonPrimitive.content)
            runCurrent()
            assertNull(app.player.value, "locked library must not start playback")

            // Unlocking with PIN allows handoff to proceed.
            assertEquals(200, control.call("POST", "/lock/unlock", """{"pin":"2468"}""").status)
            val allowed = control.call("POST", "/handoff", """{"serverId":"machine-1","ratingKey":"movie-1","positionMs":30000}""")
            assertEquals(200, allowed.status, allowed.body)
            runCurrent()
            assertNotNull(app.player.value)
        } finally {
            app.close()
            MainSwitch.reset()
        }
    }

    private companion object {
        const val SOURCES = """[{"Id":"src-1","Container":"mkv","SupportsDirectPlay":true,"MediaStreams":[{"Index":0,"Type":"Video"}]}]"""
    }
}
