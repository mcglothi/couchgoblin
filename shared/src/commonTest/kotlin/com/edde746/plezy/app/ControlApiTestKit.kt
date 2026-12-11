package com.edde746.plezy.app

import com.edde746.plezy.control.ControlRequest
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileIdentity
import com.edde746.plezy.profiles.computePinHash
import com.edde746.plezy.secrets.MemorySecretStore
import com.edde746.plezy.settings.AppSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.TestScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Small common fixture for remote-control endpoint tests. */
internal suspend fun TestScope.lockedControl(http: HttpClient? = null, pin: String = "2468", gates: List<String> = emptyList()): Pair<AppSession, AppControl> {
    val data = testData()
    data.profiles.upsert(LocalProfile(id = "owner", displayName = "Owner", createdAt = 0))
    ProfileIdentity(data).setActiveProfileId("owner")
    data.deviceSettings.set(AppSettings.libraryLockAppPin, true)
    data.deviceSettings.set(AppSettings.libraryLockGates, gates)
    val secrets = MemorySecretStore().also { it.put("app_lock.pin_hash", computePinHash(pin).encodeToByteArray()) }
    val app = AppSession(testGraph(data, http = http ?: io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine {
        respond("", io.ktor.http.HttpStatusCode.NotFound)
    }), secrets = secrets), FakeAppPlatform())
    return app to AppControl(app)
}

internal suspend fun AppControl.call(method: String, path: String, body: String? = null) =
    handle(ControlRequest(method, path, body))

internal fun responseJson(body: String): JsonObject = Json.parseToJsonElement(body).jsonObject
