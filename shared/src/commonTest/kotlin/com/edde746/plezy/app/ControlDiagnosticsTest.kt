package com.edde746.plezy.app

import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.log.CrashLogRecord
import com.edde746.plezy.log.ExitInfoRecord
import com.edde746.plezy.log.Log
import com.edde746.plezy.log.LogBuffer
import com.edde746.plezy.log.PersistentLog
import com.edde746.plezy.log.PersistentLogStore
import com.edde746.plezy.log.ThreadCensus
import com.edde746.plezy.log.ThreadGroupCount
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.*

class ControlDiagnosticsTest {
    @Test fun diagnosticsAreAvailableThroughTheRouterWithThreadCensus(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val response = AppControl(app).handle(ControlRequest("GET", "/diagnostics", null))
            assertEquals(200, response.status)
            val body = responseJson(response.body)
            assertTrue("appVersion" in body)
            assertTrue("servers" in body)
            val threads = body["threads"]!!.jsonObject
            assertTrue(threads["total"]!!.jsonPrimitive.int >= 0)
            val groups = threads["groups"]!!.jsonArray
            assertTrue(groups.size <= 15)
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test fun statusIncludesBuildIdentity(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val info = BuildInfo("0.1.0", "19da377", "2026-12-11", BuildFlavor.SIDELOADED)
        val app = AppSession(testGraph(buildInfo = info), FakeAppPlatform())
        try {
            runCurrent()
            val response = AppControl(app).handle(ControlRequest("GET", "/status", null))
            assertEquals(200, response.status)
            assertTrue(response.body.contains("\"version\":\"0.1.0\""))
            assertTrue(response.body.contains("\"commit\":\"19da377\""))
            assertTrue(response.body.contains("\"buildDate\":\"2026-12-11\""))
            assertTrue(response.body.contains("\"flavor\":\"sideloaded\""))
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test fun lockedLogsAndCrashesReturnGateBeforeReadingThem(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val data = testData().also {
            it.profiles.upsert(LocalProfile("owner", "Owner", createdAt = 0)); ProfileIdentity(it).setActiveProfileId("owner")
            it.deviceSettings.set(AppSettings.libraryLockOwner, "owner")
        }
        val app = AppSession(testGraph(data), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val logsResponse = control.handle(ControlRequest("POST", "/logs", """{"lines":1}"""))
            assertEquals(403, logsResponse.status); assertTrue(logsResponse.body.contains("gate"))
            val crashesResponse = control.handle(ControlRequest("GET", "/crashes", null))
            assertEquals(403, crashesResponse.status); assertTrue(crashesResponse.body.contains("gate"))
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test fun logsRedactASyncTokenSetAfterTheLineWasWritten(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            val token = "zq9-sync-token-never-shown-7731"
            Log.w("RedactProbe") { "probe-marker $token" }
            control.handle(ControlRequest("POST", "/sync/token", """{"token":"$token"}"""))
            val logs = control.handle(ControlRequest("POST", "/logs", """{"lines":500}"""))
            assertEquals(200, logs.status)
            assertTrue(logs.body.contains("probe-marker"), "the probe line must be in the buffer, or this test proves nothing")
            assertFalse(logs.body.contains(token))
            // Querying for the redacted secret must not match the line either.
            val probed = control.handle(ControlRequest("POST", "/logs", """{"query":"$token"}"""))
            assertEquals(200, probed.status)
            assertEquals(0, responseJson(probed.body)["lines"]!!.jsonArray.size)
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test fun logsSupportLevelQueryLinesAndPersistedSourceFilters(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val previousStore = PersistentLog.store
        val fakeStore = FakePersistentLogStore(
            entries = listOf(
                LogBuffer.Entry(100L, Log.Level.DEBUG, "Net", "persisted debug ping", null),
                LogBuffer.Entry(200L, Log.Level.INFO, "Player", "persisted info start", null),
                LogBuffer.Entry(300L, Log.Level.WARN, "Player", "persisted warn buffer slow", null),
                LogBuffer.Entry(400L, Log.Level.ERROR, "CRASH", "persisted oom crash", "pthread_create failed"),
            ),
        )
        PersistentLog.store = fakeStore
        LogBuffer.clear()
        val app = AppSession(testGraph(), FakeAppPlatform())
        try {
            runCurrent()
            val control = AppControl(app)
            Log.i("LiveTag") { "live info alpha" }
            Log.w("LiveTag") { "live warn beta" }
            Log.e("LiveTag") { "live error gamma" }

            // Live source + minimum level WARN returns WARN and ERROR only.
            val liveWarn = responseJson(control.call("POST", "/logs", """{"source":"live","level":"WARN","query":"LiveTag"}""").body)
            assertEquals("live", liveWarn["source"]!!.jsonPrimitive.content)
            val warnLines = liveWarn["lines"]!!.jsonArray.map { it.jsonObject["level"]!!.jsonPrimitive.content }
            assertEquals(listOf("WARN", "ERROR"), warnLines)

            // Persisted source + level ERROR + query matching error stack text.
            val persistedErr = responseJson(control.call("POST", "/logs", """{"source":"persisted","level":"ERROR","query":"pthread_create"}""").body)
            assertEquals("persisted", persistedErr["source"]!!.jsonPrimitive.content)
            assertEquals(1, persistedErr["total"]!!.jsonPrimitive.int)
            assertFalse(persistedErr["truncated"]!!.jsonPrimitive.boolean)
            val single = persistedErr["lines"]!!.jsonArray.single().jsonObject
            assertEquals("CRASH", single["tag"]!!.jsonPrimitive.content)

            // Limit caps response and sets truncated flag.
            val capped = responseJson(control.call("POST", "/logs", """{"source":"persisted","lines":2}""").body)
            assertEquals(4, capped["total"]!!.jsonPrimitive.int)
            assertTrue(capped["truncated"]!!.jsonPrimitive.boolean)
            assertEquals(2, capped["lines"]!!.jsonArray.size)
            assertEquals(300L, capped["lines"]!!.jsonArray[0].jsonObject["epochMillis"]!!.jsonPrimitive.long)
            assertEquals(400L, capped["lines"]!!.jsonArray[1].jsonObject["epochMillis"]!!.jsonPrimitive.long)

            // Invalid source or level rejected with 400.
            assertEquals(400, control.call("POST", "/logs", """{"source":"bogus"}""").status)
            assertEquals(400, control.call("POST", "/logs", """{"level":"FATAL"}""").status)
        } finally {
            PersistentLog.store = previousStore
            app.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun crashesEndpointReturnsExitInfoAndPersistedCrashRecords(): Unit = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val previousStore = PersistentLog.store
        val census = ThreadCensus(
            total = 412,
            groups = listOf(ThreadGroupCount("DefaultDispatcher-worker", 310), ThreadGroupCount("OkHttp", 24)),
        )
        PersistentLog.store = FakePersistentLogStore(
            crashes = listOf(
                CrashLogRecord(
                    timestamp = 1_797_050_641_123L,
                    thread = "DefaultDispatcher-worker-12",
                    message = "java.lang.OutOfMemoryError: pthread_create (1040KB stack) failed: Try again",
                    stackTrace = "java.lang.OutOfMemoryError: pthread_create\n  at kotlinx.coroutines.scheduling.CoroutineScheduler",
                    threadCensus = census,
                ),
            ),
        )
        val platform = FakeAppPlatform().apply {
            recentExitRecords = listOf(
                ExitInfoRecord(
                    reason = "crash",
                    status = 0,
                    importance = 100,
                    timestamp = 1_797_050_641_000L,
                    description = "java.lang.OutOfMemoryError: pthread_create",
                    pssKb = 204_800L,
                    rssKb = 310_000L,
                ),
            )
        }
        val app = AppSession(testGraph(), platform)
        try {
            runCurrent()
            val response = AppControl(app).call("GET", "/crashes")
            assertEquals(200, response.status)
            val body = responseJson(response.body)

            val exits = body["exits"]!!.jsonArray
            assertEquals(1, exits.size)
            val exit = exits.single().jsonObject
            assertEquals("crash", exit["reason"]!!.jsonPrimitive.content)
            assertEquals(0, exit["status"]!!.jsonPrimitive.int)
            assertEquals(100, exit["importance"]!!.jsonPrimitive.int)
            assertEquals(1_797_050_641_000L, exit["timestamp"]!!.jsonPrimitive.long)
            assertEquals("java.lang.OutOfMemoryError: pthread_create", exit["description"]!!.jsonPrimitive.content)
            assertEquals(204_800L, exit["pssKb"]!!.jsonPrimitive.long)
            assertEquals(310_000L, exit["rssKb"]!!.jsonPrimitive.long)

            val crashes = body["crashes"]!!.jsonArray
            assertEquals(1, crashes.size)
            val crash = crashes.single().jsonObject
            assertEquals(1_797_050_641_123L, crash["timestamp"]!!.jsonPrimitive.long)
            assertEquals("DefaultDispatcher-worker-12", crash["thread"]!!.jsonPrimitive.content)
            assertTrue(crash["message"]!!.jsonPrimitive.content.contains("pthread_create"))
            assertTrue(crash["stackTrace"]!!.jsonPrimitive.content.contains("CoroutineScheduler"))
            val tc = crash["threadCensus"]!!.jsonObject
            assertEquals(412, tc["total"]!!.jsonPrimitive.int)
            val groups = tc["groups"]!!.jsonArray
            assertEquals(2, groups.size)
            assertEquals("DefaultDispatcher-worker", groups[0].jsonObject["name"]!!.jsonPrimitive.content)
            assertEquals(310, groups[0].jsonObject["count"]!!.jsonPrimitive.int)
        } finally {
            PersistentLog.store = previousStore
            app.close()
            Dispatchers.resetMain()
        }
    }

    private class FakePersistentLogStore(
        private val entries: List<LogBuffer.Entry> = emptyList(),
        private val crashes: List<CrashLogRecord> = emptyList(),
    ) : PersistentLogStore {
        override fun append(epochMillis: Long, level: Log.Level, tag: String, message: String, error: String?) = Unit
        override fun readEntries(): List<LogBuffer.Entry> = entries
        override fun readCrashRecords(limit: Int): List<CrashLogRecord> = crashes.take(limit)
    }
}
