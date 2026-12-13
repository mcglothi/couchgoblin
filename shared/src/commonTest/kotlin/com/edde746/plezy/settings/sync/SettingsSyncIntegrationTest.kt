@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.edde746.plezy.settings.sync

import com.edde746.plezy.data.LocalData
import com.edde746.plezy.data.TestClock
import com.edde746.plezy.data.db.Device_setting
import com.edde746.plezy.data.inMemoryDatabase
import com.edde746.plezy.data.settings.DeviceSetting
import com.edde746.plezy.data.testData
import com.edde746.plezy.secrets.MemorySecretStore
import com.edde746.plezy.settings.AppSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/** Exercises real repositories, backup validation, the merge ledger and both HTTP Contents clients. */
class SettingsSyncIntegrationTest {
    private val devices = mutableListOf<Device>()
    private val hosts = mutableListOf<FakeGitHost>()

    @AfterTest
    fun close() {
        devices.forEach { it.sync.stop() }
        devices.forEach { it.data.close() }
        hosts.forEach { it.client.close() }
    }

    private fun host() = FakeGitHost().also { hosts += it }

    private fun TestScope.device(clazz: SyncDeviceClass, host: FakeGitHost, scheduled: Boolean = false) =
        Device(clazz, host, if (scheduled) StandardTestDispatcher(testScheduler) else null).also { devices += it }

    @Test
    fun pullingAnOldSidebarDocumentUsesTheSharedMigration() = runTest {
        val host = host()
        val target = device(SyncDeviceClass.TV, host)
        val at = Instant.parse("2026-01-01T00:00:00Z")
        target.configure()
        host.plant(SHARED, mapOf(
            "sidebar_library_pins" to remote("stringList", JsonArray(listOf(JsonPrimitive("server:shows"), JsonPrimitive("server:movies"))), at),
            "show_explore_tab" to remote("bool", JsonPrimitive(false), at),
        ), at)

        target.pull()

        val layout = target.value(AppSettings.sidebarLayout)
        assertEquals(listOf("library:server:shows", "library:server:movies"), layout.filter { it.id.startsWith("library:") && it.visible }.map { it.id })
        assertFalse(layout.single { it.id == "dest:explore" }.visible)
    }

    @Test
    fun twoDevicesRoundTrip() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host)
        a.configure()
        a.set(AppSettings.enableHdr, false)
        assertTrue(a.sync.push().pushed > 0)

        b.configure()
        val first = b.sync.preview()
        assertEquals(bool(false), first.applies.single { it.key == AppSettings.enableHdr.key }.to)
        assertTrue(b.sync.pull(first).applied > 0)
        assertEquals(a.value(AppSettings.enableHdr), b.value(AppSettings.enableHdr))

        b.advance()
        b.set(AppSettings.enableHardwareDecoding, false)
        b.sync.push()
        a.advance(2_000)
        val back = a.sync.preview()
        assertEquals(bool(false), back.applies.single { it.key == AppSettings.enableHardwareDecoding.key }.to)
        a.sync.pull(back)
        assertEquals(b.value(AppSettings.enableHardwareDecoding), a.value(AppSettings.enableHardwareDecoding))
    }

    @Test
    fun aBlankTokenKeepsTheSavedOneAndIsRefusedWithoutOne() = runTest {
        val host = host()
        val fresh = device(SyncDeviceClass.PHONE, host)
        assertFailsWith<SyncError.Auth> { fresh.configure(token = "") }
        assertFalse(fresh.sync.isEnabled())

        val a = device(SyncDeviceClass.TV, host)
        a.configure(token = "first-credential")
        a.configure(token = "  ")
        assertEquals("first-credential", a.secrets.get("settings_sync.token")?.decodeToString())
        a.sync.push()
        assertTrue(host.requests.filter { it.method != HttpMethod.Get }.all { it.headers[HttpHeaders.Authorization] == "Bearer first-credential" })
    }

    @Test
    fun anEmptyPathPrefixWritesAtTheRepositoryRoot() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        a.sync.configure(SyncConfig("github", GITHUB_API, "o", "r", pathPrefix = "/"), "test-credential")
        a.set(AppSettings.enableHdr, false)
        a.sync.push()
        assertTrue("settings.json" in host.files, host.files.keys.toString())
        assertTrue(host.requests.none { "//" in it.url.encodedPath }, host.requests.map { it.url.encodedPath }.toString())
    }

    @Test
    fun testConnectionReportsAMissingRepository() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        a.configure()
        a.sync.testConnection()
        host.repoExists = false
        assertFailsWith<SyncError.NotFound> { a.sync.testConnection() }
        val f = device(SyncDeviceClass.TV, host)
        f.configure(provider = "forgejo")
        assertFailsWith<SyncError.NotFound> { f.sync.testConnection() }
    }

    @Test
    fun pushDoesNotRevertRemoteChangeItHasNotPulled() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host)
        a.configure()
        a.set(AppSettings.enableHdr, false)
        a.sync.push()
        b.configure()
        b.pull()
        assertFalse(b.value(AppSettings.enableHdr))

        a.advance()
        a.set(AppSettings.enableHdr, true)
        a.sync.push()
        b.advance(2_000)
        b.set(AppSettings.enableHardwareDecoding, false)
        b.sync.push()

        assertEquals(JsonPrimitive(true), host.prefs(SHARED).getValue(AppSettings.enableHdr.key).jsonObject["value"])
        assertEquals(JsonPrimitive(false), host.prefs(SHARED).getValue(AppSettings.enableHardwareDecoding.key).jsonObject["value"])
        assertFalse(b.value(AppSettings.enableHdr), "push must leave the unpulled value local")
        val plan = b.sync.preview()
        assertEquals(bool(true), plan.applies.single { it.key == AppSettings.enableHdr.key }.to)
        b.sync.pull(plan)
        assertTrue(b.value(AppSettings.enableHdr))
    }

    @Test
    fun conflictLastWriteWinsWhenLocalEditIsLater() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host, scheduled = true)
        a.configure()
        a.set(AppSettings.seekTimeSmall, 10)
        a.sync.push()
        b.configure()
        b.sync.attach(backgroundScope)
        runCurrent()
        b.pull()
        runCurrent()

        a.advance()
        a.set(AppSettings.seekTimeSmall, 15)
        val remoteAt = a.clock.now()
        a.sync.push()
        b.advance(2_000)
        b.set(AppSettings.seekTimeSmall, 30)
        val localAt = b.clock.now()
        runCurrent()
        b.advance(5_000) // Preview time must not replace the actual edit stamp.

        val plan = b.sync.preview()
        val conflict = plan.conflicts.single { it.key == AppSettings.seekTimeSmall.key }
        assertEquals("local", conflict.winner)
        assertEquals(localAt, conflict.localAt)
        assertEquals(remoteAt, conflict.remoteAt)
        assertEquals(int(30), plan.pushes.single { it.key == AppSettings.seekTimeSmall.key }.to)
        assertEquals("local", b.sync.push().conflicts.single { it.key == AppSettings.seekTimeSmall.key }.winner)
        a.pull()
        assertEquals(30, a.value(AppSettings.seekTimeSmall))
        assertEquals(30, b.value(AppSettings.seekTimeSmall))
        assertEquals(JsonPrimitive(30), host.prefs(SHARED).getValue(AppSettings.seekTimeSmall.key).jsonObject["value"])
    }

    @Test
    fun conflictLastWriteWinsWhenRemoteEditIsLater() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host, scheduled = true)
        a.configure()
        a.set(AppSettings.seekTimeSmall, 10)
        a.sync.push()
        b.configure()
        b.sync.attach(backgroundScope)
        runCurrent()
        b.pull()
        runCurrent()

        b.advance()
        b.set(AppSettings.seekTimeSmall, 15)
        val localAt = b.clock.now()
        runCurrent()
        a.advance(2_000)
        a.set(AppSettings.seekTimeSmall, 30)
        val remoteAt = a.clock.now()
        a.sync.push()
        b.advance(5_000)

        val plan = b.sync.preview()
        val conflict = plan.conflicts.single { it.key == AppSettings.seekTimeSmall.key }
        assertEquals("remote", conflict.winner)
        assertEquals(localAt, conflict.localAt)
        assertEquals(remoteAt, conflict.remoteAt)
        assertEquals(int(30), plan.applies.single { it.key == AppSettings.seekTimeSmall.key }.to)
        b.sync.pull(plan)
        runCurrent()
        assertEquals(30, a.value(AppSettings.seekTimeSmall))
        assertEquals(30, b.value(AppSettings.seekTimeSmall))
        assertTrue(b.sync.preview().pushes.none { it.key == AppSettings.seekTimeSmall.key })
    }

    @Test
    fun resetTombstoneRemovesTheOtherDevicesRow() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host)
        a.configure()
        a.set(AppSettings.enableHdr, false)
        a.sync.push()
        b.configure()
        b.pull()
        assertEquals("false", b.stored(AppSettings.enableHdr.key))

        a.advance()
        a.data.deviceSettings.reset(AppSettings.enableHdr)
        a.sync.push()
        val tombstone = host.prefs(SHARED).getValue(AppSettings.enableHdr.key).jsonObject
        assertEquals(JsonPrimitive(true), tombstone["deleted"])
        assertFalse("value" in tombstone)
        val plan = b.sync.preview()
        assertNull(plan.applies.single { it.key == AppSettings.enableHdr.key }.to)
        b.sync.pull(plan)
        assertNull(b.stored(AppSettings.enableHdr.key))
        assertEquals(AppSettings.enableHdr.default, b.value(AppSettings.enableHdr))
    }

    @Test
    fun layeringKeepsDeviceClassKeysOutOfSharedSettingsAndOtherClasses() = runTest {
        val host = host()
        val tv = device(SyncDeviceClass.TV, host)
        val phone = device(SyncDeviceClass.PHONE, host)
        // Establish the phone's own layer/base so a planted shared key cannot masquerade as a local push either.
        phone.configure()
        phone.set(AppSettings.libraryDensity, 2)
        phone.sync.push()
        tv.configure()
        tv.set(AppSettings.libraryDensity, 4)
        tv.sync.push()

        assertEquals(JsonPrimitive(4), host.prefs(TV).getValue(AppSettings.libraryDensity.key).jsonObject["value"])
        assertFalse(AppSettings.libraryDensity.key in host.prefs(SHARED))
        val plan = phone.sync.preview()
        assertTrue(plan.applies.none { it.key == AppSettings.libraryDensity.key })
        phone.sync.pull(plan)
        assertEquals(2, phone.value(AppSettings.libraryDensity))

        host.plant(SHARED, host.prefs(SHARED) + (AppSettings.libraryDensity.key to remote("int", JsonPrimitive(5), tv.clock.now())), tv.clock.now())
        val poisoned = phone.sync.preview()
        assertFalse(AppSettings.libraryDensity.key in poisoned.keys())
        phone.sync.pull(poisoned)
        assertEquals(2, phone.value(AppSettings.libraryDensity))
    }

    @Test
    fun secretsNeverLeaveAndRemoteSecurityRowsAreIgnored() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host)
        val secret = "SYNTHETIC-CREDENTIAL-DO-NOT-EXPORT"
        a.configure(token = secret)
        a.secrets.put("plex_token", secret.encodeToByteArray())
        a.seed(
            "library_locks" to "[\"server:private\"]",
            "library_lock_owner" to JsonPrimitive("owner-a").toString(),
            "library_lock_app_pin" to "true",
            "library_lock_idle_minutes" to "15",
            "library_lock_gates" to "[\"SETTINGS=on\"]",
            "settings_sync_private" to JsonPrimitive(secret).toString(),
        )
        a.set(AppSettings.enableHdr, false)
        a.sync.push()
        assertTrue(host.files.isNotEmpty())
        for ((path, file) in host.files) {
            val text = file.first.decodeToString()
            for (forbidden in listOf(secret, "library_lock", "settings_sync", "token")) {
                assertFalse(text.contains(forbidden), "$path leaked $forbidden")
            }
        }

        b.configure()
        b.seed("library_locks" to "[\"local:private\"]", "library_lock_app_pin" to "false")
        val forbidden = setOf("library_locks", "library_lock_owner", "library_lock_app_pin", "settings_sync_config", "plex_token")
        val before = forbidden.associateWith { b.stored(it) }
        val at = a.clock.now()
        host.plant(SHARED, host.prefs(SHARED) + mapOf(
            "library_locks" to remote("stringList", JsonArray(listOf(JsonPrimitive("remote:private"))), at),
            "library_lock_owner" to remote("string", JsonPrimitive("intruder"), at),
            "library_lock_app_pin" to remote("bool", JsonPrimitive(true), at),
            "settings_sync_config" to remote("string", JsonPrimitive("{\"provider\":\"forgejo\"}"), at),
            "plex_token" to remote("string", JsonPrimitive("remote-credential"), at),
        ), at)
        val plan = b.sync.preview()
        assertTrue(plan.applies.any { it.key == AppSettings.enableHdr.key }, "the document was read")
        assertTrue(plan.keys().intersect(forbidden).isEmpty())
        b.sync.pull(plan)
        assertEquals(before, forbidden.associateWith { b.stored(it) })
        assertFalse(b.value(AppSettings.enableHdr))
    }

    @Test
    fun pinGatesStaySharedRequireUnlockAndExcludeAlwaysOnGates() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host)
        val portable = listOf("SEERR_REQUEST=on", "SETTINGS=off")
        a.configure()
        a.gates.values = portable + "LIBRARIES=off" + "SETTINGS_PROFILES_AND_LOCK=off"
        a.sync.push()
        val exported = host.prefs(SHARED).getValue(SyncKeys.PIN_LOCK_GATES).jsonObject
        assertEquals(JsonArray(portable.map(::JsonPrimitive)), exported["value"])
        for (path in host.files.keys.filter { "/devices/" in it }) {
            assertFalse(SyncKeys.PIN_LOCK_GATES in host.prefs(path))
            assertFalse(host.files.getValue(path).first.decodeToString().contains("LIBRARIES"))
        }

        // A hostile remote bypasses the export boundary; the engine must still filter before calling the fake.
        val at = a.clock.now()
        host.plant(SHARED, host.prefs(SHARED) + (SyncKeys.PIN_LOCK_GATES to remote(
            "stringList", JsonArray((portable + "LIBRARIES=off" + "SETTINGS_PROFILES_AND_LOCK=off").map(::JsonPrimitive)), at,
        )), at)
        b.configure()
        b.gates.locked = true
        val blocked = b.pull()
        assertEquals(listOf(SyncKeys.PIN_LOCK_GATES), blocked.blocked.map { it.key })
        assertTrue(b.gates.values.isEmpty())
        val retry = b.sync.preview()
        assertTrue(retry.applies.any { it.key == SyncKeys.PIN_LOCK_GATES }, "blocked work must not advance the ledger")
        b.gates.locked = false
        assertTrue(b.sync.pull(retry).blocked.isEmpty())
        assertEquals(portable, b.gates.values)
        assertTrue(b.gates.values.none { it.startsWith("LIBRARIES=") || it.startsWith("SETTINGS_PROFILES_AND_LOCK=") })
    }

    @Test
    fun githubAuthHeaderAndNewlineDecode() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host)
        a.configure(token = "github-test-credential")
        a.set(AppSettings.enableHdr, false)
        a.sync.push()
        assertTrue(Base64.encode(host.files.getValue(SHARED).first).length > 60)
        b.configure(token = "github-test-credential")
        b.pull() // The fake wraps base64 with newlines every 60 characters, as GitHub does.
        assertFalse(b.value(AppSettings.enableHdr))
        assertTrue(host.requests.isNotEmpty())
        host.requests.forEach { request ->
            assertEquals("Bearer github-test-credential", request.headers[HttpHeaders.Authorization])
            assertEquals("application/vnd.github+json", request.headers[HttpHeaders.Accept])
            assertEquals("2022-11-28", request.headers["X-GitHub-Api-Version"])
            assertTrue(request.url.encodedPath.startsWith("/repos/o/r/contents/"))
            if (request.method == HttpMethod.Get) assertEquals("main", request.url.parameters["ref"])
        }
    }

    @Test
    fun forgejoTokenHeaderPostThenPut() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        a.configure(provider = "forgejo", token = "forgejo-test-credential")
        a.set(AppSettings.enableHdr, false)
        a.sync.push()
        val firstSha = host.files.getValue(SHARED).second
        a.advance()
        a.set(AppSettings.enableHdr, true)
        a.sync.push()

        val writes = host.writes(SHARED)
        assertEquals(listOf(HttpMethod.Post, HttpMethod.Put), writes.map { it.method })
        assertNull(writes.first().jsonBody()["sha"])
        assertEquals(JsonPrimitive(firstSha), writes.last().jsonBody()["sha"])
        assertEquals(JsonPrimitive(true), host.prefs(SHARED).getValue(AppSettings.enableHdr.key).jsonObject["value"])
        host.requests.forEach { request ->
            assertEquals("token forgejo-test-credential", request.headers[HttpHeaders.Authorization])
            assertTrue(request.url.encodedPath.startsWith("/api/v1/repos/o/r/contents/"))
            if (request.method == HttpMethod.Get) assertEquals("main", request.url.parameters["ref"])
        }
        writes.forEach { assertEquals(JsonPrimitive("main"), it.jsonBody()["branch"]) }
    }

    @Test
    fun stalePutRetriesAndStoresTheChange() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        a.configure()
        a.set(AppSettings.enableHdr, false)
        a.sync.push()
        val writesBefore = host.writes(SHARED).size
        val readsBefore = host.requests.count { it.method == HttpMethod.Get && it.url.encodedPath.endsWith(SHARED) }
        a.advance()
        a.set(AppSettings.enableHdr, true)
        host.failNextPutWith = HttpStatusCode.Conflict

        assertEquals(1, a.sync.push().pushed)
        assertNull(host.failNextPutWith)
        assertEquals(writesBefore + 2, host.writes(SHARED).size)
        assertTrue(host.requests.count { it.method == HttpMethod.Get && it.url.encodedPath.endsWith(SHARED) } >= readsBefore + 2)
        assertEquals(JsonPrimitive(true), host.prefs(SHARED).getValue(AppSettings.enableHdr.key).jsonObject["value"])
    }

    @Test
    fun unauthorizedIsAuthError() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        a.configure()
        a.set(AppSettings.enableHdr, false)
        host.status = HttpStatusCode.Unauthorized

        assertFailsWith<SyncError.Auth> { a.sync.push() }
        assertTrue(host.requests.isNotEmpty())
        assertTrue(host.files.isEmpty())
    }

    @Test
    fun transportExceptionIsNetworkError() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        a.configure()
        a.set(AppSettings.enableHdr, false)
        host.transportFailure = IllegalStateException("synthetic transport failure")

        val error = assertFailsWith<SyncError.Network> { a.sync.push() }
        assertEquals("synthetic transport failure", assertIs<IllegalStateException>(error.cause).message)
        assertTrue(host.requests.isNotEmpty())
        assertTrue(host.files.isEmpty())
    }

    @Test
    fun stampsFromAnEarlierRunSurviveTheNextRunsEdits() = runTest {
        val host = host()
        val b = device(SyncDeviceClass.PHONE, host, scheduled = true)
        b.configure()
        val earlier = Instant.parse("2026-01-01T00:00:00Z")
        // An earlier run of the app stamped this edit; this run's stamper starts empty.
        b.set(AppSettings.settingsSyncStamps, buildJsonObject { put(AppSettings.enableHdr.key, earlier.toString()) })
        b.sync.attach(backgroundScope)
        runCurrent()
        b.advance()
        b.set(AppSettings.enableHardwareDecoding, false)
        runCurrent()
        val stamps = b.value(AppSettings.settingsSyncStamps)
        assertEquals(JsonPrimitive(earlier.toString()), stamps?.get(AppSettings.enableHdr.key))
        assertEquals(JsonPrimitive(b.clock.now().toString()), stamps?.get(AppSettings.enableHardwareDecoding.key))
    }

    @Test
    fun aPullSettlesOnThePreviewedRemoteNotALaterOne() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host)
        a.configure()
        a.set(AppSettings.seekTimeSmall, 11)
        a.sync.push()
        b.configure()
        b.pull()
        b.advance()
        b.set(AppSettings.seekTimeSmall, 22) // B's own edit, still to push.
        val plan = b.sync.preview()
        assertTrue(plan.pushes.any { it.key == AppSettings.seekTimeSmall.key })

        // Another device writes the same key between B's preview and its pull.
        a.advance(5_000)
        a.set(AppSettings.seekTimeSmall, 33)
        a.sync.push()
        b.sync.pull(plan)

        // B's next merge still sees both sides changed: a conflict, not a silent overwrite of A's newer value.
        b.advance(10_000)
        val next = b.sync.preview()
        assertTrue(next.conflicts.any { it.key == AppSettings.seekTimeSmall.key }, next.toString())
    }

    @Test
    fun appliedGatesCountInThePullResult() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host)
        a.configure()
        a.gates.values = listOf("SEERR_REQUEST=on")
        a.sync.push()
        b.configure()
        assertEquals(1, b.pull().applied)
        assertEquals(listOf("SEERR_REQUEST=on"), b.gates.values)
    }

    @Test
    fun aLocalGateChoiceIsStampedWhenItChanges() = runTest {
        val host = host()
        val b = device(SyncDeviceClass.PHONE, host, scheduled = true)
        b.configure()
        b.sync.attach(backgroundScope)
        runCurrent()
        b.advance(3_000)
        b.set(AppSettings.libraryLockGates, listOf("SEERR_REQUEST=on"))
        runCurrent()
        assertEquals(JsonPrimitive(b.clock.now().toString()), b.value(AppSettings.settingsSyncStamps)?.get(SyncKeys.PIN_LOCK_GATES))
    }

    @Test
    fun stamperIgnoresPullWritesButStampsTheNextLocalEdit() = runTest {
        val host = host()
        val a = device(SyncDeviceClass.TV, host)
        val b = device(SyncDeviceClass.PHONE, host, scheduled = true)
        a.configure()
        a.set(AppSettings.enableHdr, false)
        a.sync.push()
        val remoteAt = host.prefs(SHARED).getValue(AppSettings.enableHdr.key).jsonObject.getValue("modifiedAt")
        b.configure()
        b.sync.attach(backgroundScope)
        runCurrent() // Subscribe and establish the literal-row baseline before the pull writes.
        b.advance(10_000)
        b.pull()
        runCurrent()
        assertFalse(b.value(AppSettings.enableHdr))
        assertEquals(remoteAt, b.value(AppSettings.settingsSyncStamps)?.get(AppSettings.enableHdr.key))

        b.advance(10_000)
        runCurrent()
        val plan = b.sync.preview()
        assertTrue(plan.pushes.none { it.key == AppSettings.enableHdr.key })
        val sharedSha = host.files.getValue(SHARED).second
        assertEquals(0, b.sync.push().pushed)
        assertEquals(sharedSha, host.files.getValue(SHARED).second)
        assertEquals(remoteAt, b.value(AppSettings.settingsSyncStamps)?.get(AppSettings.enableHdr.key))

        b.advance()
        b.set(AppSettings.enableHdr, true)
        runCurrent()
        assertEquals(JsonPrimitive(b.clock.now().toString()), b.value(AppSettings.settingsSyncStamps)?.get(AppSettings.enableHdr.key))
        assertEquals(bool(true), b.sync.preview().pushes.single { it.key == AppSettings.enableHdr.key }.to)
        assertEquals(1, b.sync.push().pushed)
        assertEquals(JsonPrimitive(true), host.prefs(SHARED).getValue(AppSettings.enableHdr.key).jsonObject["value"])
    }

    private class FakeGates : SyncLockGates {
        var values = emptyList<String>()
        var locked = false
        override suspend fun current(): List<String> = values.toList()
        override suspend fun apply(gates: List<String>): Boolean {
            if (locked) return false
            values = gates.toList() // Deliberately does not filter: the engine's boundary is under test.
            return true
        }
    }

    private class Device(clazz: SyncDeviceClass, host: FakeGitHost, dispatcher: CoroutineDispatcher? = null) {
        val time = TestClock()
        val clock = object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(time.now)
        }
        // The usual testData fixture, with AppTestKit's scheduler-backed equivalent for observer tests.
        val data = if (dispatcher == null) testData(time) else LocalData(inMemoryDatabase(), { time.now }, dispatcher)
        val secrets = MemorySecretStore()
        val gates = FakeGates()
        val sync = SettingsSync(data.settingsBackup, data.deviceSettings, secrets, gates, SettingsSync.defaultProvider(host.client), clock, clazz)

        suspend fun configure(provider: String = "github", token: String = "test-credential") = sync.configure(
            SyncConfig(provider, if (provider == "forgejo") FORGEJO_BASE else GITHUB_API, "o", "r"), token,
        )

        fun advance(millis: Long = 1_000) { time.now += millis }
        suspend fun <T> set(setting: DeviceSetting<T>, value: T) = data.deviceSettings.set(setting, value)
        suspend fun <T> value(setting: DeviceSetting<T>): T = data.deviceSettings.value(setting)
        suspend fun pull(): PullResult = sync.pull(sync.preview())
        suspend fun seed(vararg rows: Pair<String, String>) = data.db.write {
            rows.forEach { (key, value) -> q.deviceSettingQueries.upsert(Device_setting(key, value)) }
        }
        suspend fun stored(key: String): String? = data.db.read { deviceSettingQueries.selectByKey(key).executeAsOneOrNull() }
    }

    /** One in-memory repository, served through either host's real Contents API protocol. */
    private class FakeGitHost {
        val files = mutableMapOf<String, Pair<ByteArray, String>>()
        private var shaCounter = 0
        val requests = mutableListOf<HttpRequestData>()
        var failNextPutWith: HttpStatusCode? = null
        var status: HttpStatusCode? = null
        var transportFailure: Throwable? = null
        var repoExists = true

        val client = HttpClient(MockEngine { request ->
            requests += request
            transportFailure?.let { throw it }
            val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            status?.let { return@MockEngine respond("{}", it, jsonHeaders) }
            val forgejo = request.url.host == "forgejo.example.test"
            assertEquals(if (forgejo) "forgejo.example.test" else "github.example.test", request.url.host)
            val repoPath = if (forgejo) "/api/v1/repos/o/r" else "/repos/o/r"
            if (request.method == HttpMethod.Get && request.url.encodedPath.startsWith("$repoPath/branches/")) {
                val known = request.url.encodedPath == "$repoPath/branches/main" && request.url.encodedPath.startsWith("/") && repoExists
                return@MockEngine respond("{}", if (known) HttpStatusCode.OK else HttpStatusCode.NotFound, jsonHeaders)
            }
            val prefix = "$repoPath/contents/"
            assertTrue(request.url.encodedPath.startsWith(prefix), request.url.toString())
            val path = request.url.encodedPath.removePrefix(prefix)
            val existing = files[path]
            if (request.method == HttpMethod.Get) {
                assertEquals("main", request.url.parameters["ref"])
                if (existing == null) return@MockEngine respond("{}", HttpStatusCode.NotFound, jsonHeaders)
                val body = buildJsonObject {
                    put("content", Base64.encode(existing.first).chunked(60).joinToString("\n"))
                    put("sha", existing.second)
                }
                return@MockEngine respond(body.toString(), HttpStatusCode.OK, jsonHeaders)
            }
            assertTrue(request.method == HttpMethod.Put || (forgejo && request.method == HttpMethod.Post))
            if (request.method == HttpMethod.Put) failNextPutWith?.let {
                failNextPutWith = null
                return@MockEngine respond("{}", it, jsonHeaders)
            }
            assertEquals("application/json", request.body.contentType?.toString()?.substringBefore(';'))
            val body = request.jsonBody()
            assertEquals(JsonPrimitive("main"), body["branch"])
            val suppliedSha = body["sha"]?.jsonPrimitive?.content
            val stale = when {
                forgejo && request.method == HttpMethod.Post -> existing != null
                forgejo -> existing == null || suppliedSha != existing.second
                else -> existing != null && suppliedSha != existing.second
            }
            if (stale) return@MockEngine respond("{}", HttpStatusCode.Conflict, jsonHeaders)
            val sha = nextSha()
            files[path] = Base64.decode(body.getValue("content").jsonPrimitive.content) to sha
            val response = buildJsonObject { put("content", buildJsonObject { put("sha", sha) }) }
            respond(response.toString(), if (existing == null) HttpStatusCode.Created else HttpStatusCode.OK, jsonHeaders)
        })

        fun prefs(path: String): JsonObject = Json.parseToJsonElement(files.getValue(path).first.decodeToString()).jsonObject.getValue("prefs").jsonObject
        fun writes(path: String): List<HttpRequestData> = requests.filter { it.method != HttpMethod.Get && it.url.encodedPath.endsWith("/contents/$path") }
        fun plant(path: String, prefs: Map<String, JsonElement>, at: Instant) {
            val doc = buildJsonObject {
                put("syncFormat", 1)
                put("updatedAt", at.toString())
                put("updatedBy", "host")
                put("prefs", JsonObject(prefs))
            }
            files[path] = doc.toString().encodeToByteArray() to nextSha()
        }
        private fun nextSha() = "sha-${++shaCounter}"
    }

    private fun MergePlan.keys(): Set<String> = (applies.map { it.key } + pushes.map { it.key } + conflicts.map { it.key } + blocked.map { it.key }).toSet()

    private fun bool(value: Boolean) = buildJsonObject { put("type", "bool"); put("value", value) }
    private fun int(value: Int) = buildJsonObject { put("type", "int"); put("value", value) }
    private fun remote(type: String, value: JsonElement, at: Instant) = buildJsonObject {
        put("type", type)
        put("value", value)
        put("modifiedAt", at.toString())
    }

    private companion object {
        const val GITHUB_API = "https://github.example.test"
        const val FORGEJO_BASE = "https://forgejo.example.test"
        const val SHARED = "couchgoblin/settings.json"
        const val TV = "couchgoblin/devices/tv.json"

        fun HttpRequestData.jsonBody(): JsonObject = Json.parseToJsonElement((body as TextContent).text).jsonObject
    }
}
