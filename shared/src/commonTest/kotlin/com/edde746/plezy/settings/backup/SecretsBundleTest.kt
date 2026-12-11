package com.edde746.plezy.settings.backup

import com.edde746.plezy.arr.ArrConnection
import com.edde746.plezy.arr.ArrService
import com.edde746.plezy.data.connections.StoredConnection
import com.edde746.plezy.model.BackendKind
import com.edde746.plezy.monitoring.MonitorService
import com.edde746.plezy.monitoring.ServiceConnection
import com.edde746.plezy.profiles.LocalProfile
import com.edde746.plezy.profiles.ProfileConnection
import com.edde746.plezy.seerr.SeerrAuthMethod
import com.edde746.plezy.seerr.SeerrSession
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecretsBundleTest {
    @Test fun collectExcludesDeviceSecretsAndRestoreMergesIdentities() = runTest {
        val source = BackupTestData()
        try {
            source.connections.upsert(StoredConnection("plex", BackendKind.PLEX, Json.parseToJsonElement("""{"accountToken":"tok-FAKE-account","clientIdentifier":"cid","accountLabel":"me","activeProfile":null,"servers":[{"name":"Plex Test","clientIdentifier":"server-1","accessToken":"tok-FAKE-server","connections":[{"protocol":"http","address":"127.0.0.1","port":32400,"uri":"http://127.0.0.1:32400"}],"owned":true,"product":null,"platform":null,"lastSeenAt":null}]}""").jsonObject, 1))
            source.connections.upsert(StoredConnection("jelly", BackendKind.JELLYFIN, Json.parseToJsonElement("""{"baseUrl":"https://jelly.example.test","baseUrls":["https://jelly.example.test"],"serverName":"Jelly Test","serverMachineId":"machine","userId":"user","userName":"test","accessToken":"tok-FAKE-jelly","deviceId":"device","isAdministrator":false,"primaryImageTag":null}""").jsonObject, 2))
            source.profiles.upsert(LocalProfile("local", "Local", pinHash = "pin-FAKE-hash", createdAt = 1))
            source.bindings.upsert(ProfileConnection("local", "plex", "tok-FAKE-binding", "user", true))
            source.bindings.upsert(ProfileConnection("remote", "jelly", "tok-FAKE-remote-binding", "remote-user", true))
            listOf("local", "remote").forEach { id ->
                source.arr(id).put(ArrService.SONARR, ArrConnection("https://arr.example.test", "key-FAKE-$id"))
                source.monitoring(id).put(MonitorService.SABNZBD, ServiceConnection("https://mon.example.test", "key-FAKE-mon-$id"))
                source.seerr.save(id, SeerrSession("https://seerr.example.test", SeerrAuthMethod.API_KEY, "", "key-FAKE-seerr-$id", "cookie-FAKE-$id", 1, 1, id, "Seerr", createdAt = 1))
            }
            listOf("app_lock.pin_hash", "fork.remoteControl.token", "settings_sync.token").forEach { key ->
                source.secrets.put(key, "tok-FAKE-local-$key".encodeToByteArray())
            }
            val bytes = source.bundle().collect()
            val text = bytes.decodeToString()
            listOf("pin-FAKE-hash", "tok-FAKE-local-app_lock.pin_hash", "tok-FAKE-local-fork.remoteControl.token", "tok-FAKE-local-settings_sync.token").forEach {
                assertFalse(text.contains(it))
            }
            assertTrue(text.contains("tok-FAKE-server"))

            val target = BackupTestData()
            try {
                target.connections.upsert(StoredConnection("existing", BackendKind.JELLYFIN, Json.parseToJsonElement("""{"baseUrl":"https://kept.example.test","baseUrls":["https://kept.example.test"],"serverName":"Kept","serverMachineId":"kept","userId":"user","userName":"test","accessToken":"tok-FAKE-kept","deviceId":"device","isAdministrator":false,"primaryImageTag":null}""").jsonObject, 3))
                target.profiles.upsert(LocalProfile("local", "Old", pinHash = "pin-FAKE-keep", createdAt = 1))
                target.bundle().restore(bytes)
                assertEquals(3, target.connections.list().size)
                assertTrue(target.connections.list().first { it.id == "plex" }.config.toString().contains("tok-FAKE-server"))
                assertEquals("tok-FAKE-binding", target.bindings.get("local", "plex")?.userToken)
                assertEquals("key-FAKE-local", target.arr("local").get(ArrService.SONARR)?.apiKey)
                assertEquals("key-FAKE-mon-remote", target.monitoring("remote").get(MonitorService.SABNZBD)?.apiKey)
                assertEquals("key-FAKE-seerr-remote", target.seerr.load("remote")?.secret)
                assertEquals("pin-FAKE-keep", target.profiles.list().single { it.id == "local" }.pinHash)
            } finally { target.close() }
        } finally { source.close() }
    }
}
