package com.edde746.plezy.app

import com.edde746.plezy.updates.UpdateInstallerControl
import com.edde746.plezy.updates.UpdateStatus
import com.edde746.plezy.updates.parseLatestApkRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class ControlUpdatesTest {
    private val fixedClock = object : Clock {
        override fun now(): Instant = Instant.parse("2026-12-12T20:00:00Z")
    }

    @Test
    fun getUpdatesIsCachedWithoutNetworkCallAndPostCheckRefreshesCache(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var checkCalls = 0
        val installer = object : UpdateInstallerControl {
            override suspend fun updateStatus(): UpdateStatus {
                checkCalls++
                return UpdateStatus(currentVersion = "0.1.0", latestVersion = "0.2.0", available = true)
            }

            override suspend fun installUpdate(): UpdateStatus =
                UpdateStatus(currentVersion = "0.1.0", latestVersion = "0.2.0", available = true)
        }
        val app = AppSession(testGraph(clock = fixedClock), FakeAppPlatform(updateInstaller = installer))
        try {
            runCurrent()
            val control = AppControl(app)

            // GET /updates must not trigger a network check on page load.
            val initial = control.call("GET", "/updates")
            assertEquals(200, initial.status)
            assertEquals(0, checkCalls)
            val initialJson = responseJson(initial.body)
            assertEquals("test", initialJson["current"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, initialJson["latest"])
            assertFalse(initialJson["available"]!!.jsonPrimitive.boolean)
            assertEquals(JsonNull, initialJson["checkedAt"])
            assertEquals(JsonNull, initialJson["error"])

            // POST /updates/check performs the live check and caches the result.
            val checked = control.call("POST", "/updates/check")
            assertEquals(200, checked.status)
            assertEquals(1, checkCalls)
            val checkedJson = responseJson(checked.body)
            assertEquals("0.1.0", checkedJson["current"]!!.jsonPrimitive.content)
            assertEquals("0.2.0", checkedJson["latest"]!!.jsonPrimitive.content)
            assertTrue(checkedJson["available"]!!.jsonPrimitive.boolean)
            assertEquals("2026-12-12T20:00:00Z", checkedJson["checkedAt"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, checkedJson["error"])

            // Subsequent GET /updates returns cached status without another network call.
            val cached = control.call("GET", "/updates")
            assertEquals(200, cached.status)
            assertEquals(1, checkCalls)
            val cachedJson = responseJson(cached.body)
            assertEquals("0.2.0", cachedJson["latest"]!!.jsonPrimitive.content)
            assertTrue(cachedJson["available"]!!.jsonPrimitive.boolean)
            assertEquals("2026-12-12T20:00:00Z", cachedJson["checkedAt"]!!.jsonPrimitive.content)
        } finally {
            app.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun github404NoReleaseReturnsNoUpdateAvailableWithoutError(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val installer = object : UpdateInstallerControl {
            override suspend fun updateStatus(): UpdateStatus {
                val parsed = parseLatestApkRelease(404, """{"message":"Not Found"}""", "0.1.0", listOf("arm64-v8a"))
                return UpdateStatus("0.1.0", parsed.latestVersion, parsed.available)
            }

            override suspend fun installUpdate(): UpdateStatus = error("nothing to install")
        }
        val app = AppSession(testGraph(clock = fixedClock), FakeAppPlatform(updateInstaller = installer))
        try {
            runCurrent()
            val control = AppControl(app)
            val response = control.call("POST", "/updates/check")
            assertEquals(200, response.status)
            val body = responseJson(response.body)
            assertEquals("0.1.0", body["current"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, body["latest"])
            assertFalse(body["available"]!!.jsonPrimitive.boolean)
            assertEquals("2026-12-12T20:00:00Z", body["checkedAt"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, body["error"])
        } finally {
            app.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun updateErrorsReturnStructuredResponsesNever500(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val installer = object : UpdateInstallerControl {
            override suspend fun updateStatus(): UpdateStatus = error("Update check answered HTTP 503")
            override suspend fun installUpdate(): UpdateStatus = error("Allow CouchGoblin to install unknown apps")
        }
        val app = AppSession(testGraph(clock = fixedClock), FakeAppPlatform(updateInstaller = installer))
        try {
            runCurrent()
            val control = AppControl(app)

            val failedCheck = control.call("POST", "/updates/check")
            assertEquals(200, failedCheck.status)
            val body = responseJson(failedCheck.body)
            assertFalse(body["available"]!!.jsonPrimitive.boolean)
            assertEquals("Update check answered HTTP 503", body["error"]!!.jsonPrimitive.content)
            assertEquals("2026-12-12T20:00:00Z", body["checkedAt"]!!.jsonPrimitive.content)

            val failedInstall = control.call("POST", "/updates/install")
            assertNotEquals(500, failedInstall.status)
            assertEquals(409, failedInstall.status)
            assertTrue(responseJson(failedInstall.body)["error"]!!.jsonPrimitive.content.contains("unknown apps"))
        } finally {
            app.close()
            Dispatchers.resetMain()
        }
    }
}
