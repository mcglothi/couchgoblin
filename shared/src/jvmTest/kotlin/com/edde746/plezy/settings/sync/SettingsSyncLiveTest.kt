package com.edde746.plezy.settings.sync

import com.edde746.plezy.data.TestClock
import com.edde746.plezy.data.testData
import com.edde746.plezy.secrets.MemorySecretStore
import com.edde746.plezy.settings.AppSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Fork: opt-in round trip against a real Forgejo/Gitea or GitHub repository. Skipped unless CG_SYNC_LIVE_TOKEN is set;
 * CG_SYNC_LIVE_PROVIDER (forgejo|github), CG_SYNC_LIVE_BASE, CG_SYNC_LIVE_OWNER, CG_SYNC_LIVE_REPO and
 * CG_SYNC_LIVE_PREFIX pick the target. It writes under the prefix, so point it at a scratch repository or path.
 */
class SettingsSyncLiveTest {
    private class Gates : SyncLockGates {
        var values = emptyList<String>()
        override suspend fun current(): List<String> = values
        override suspend fun apply(gates: List<String>): Boolean { values = gates; return true }
    }

    private class Device(clazz: SyncDeviceClass, http: HttpClient, start: Long) {
        val time = TestClock().also { it.now = start }
        val data = testData(time)
        val sync = SettingsSync(data.settingsBackup, data.deviceSettings, MemorySecretStore(), Gates(),
            SettingsSync.defaultProvider(http), object : Clock { override fun now() = Instant.fromEpochMilliseconds(time.now) }, clazz)
    }

    @Test
    fun twoDevicesRoundTripAgainstARealHost() = runBlocking {
        val token = System.getenv("CG_SYNC_LIVE_TOKEN")?.takeIf { it.isNotBlank() } ?: return@runBlocking
        val provider = System.getenv("CG_SYNC_LIVE_PROVIDER") ?: "forgejo"
        val config = SyncConfig(provider, System.getenv("CG_SYNC_LIVE_BASE"), System.getenv("CG_SYNC_LIVE_OWNER")!!,
            System.getenv("CG_SYNC_LIVE_REPO")!!, pathPrefix = System.getenv("CG_SYNC_LIVE_PREFIX") ?: "couchgoblin-livetest")
        HttpClient(OkHttp).use { http ->
            val now = System.currentTimeMillis()
            val tv = Device(SyncDeviceClass.TV, http, now)
            val phone = Device(SyncDeviceClass.PHONE, http, now)
            try {
                tv.sync.configure(config, token)
                tv.sync.testConnection()
                val hdr = !tv.data.deviceSettings.value(AppSettings.enableHdr)
                tv.data.deviceSettings.set(AppSettings.enableHdr, hdr)
                assertTrue(tv.sync.push().pushed > 0, "TV pushed nothing")

                phone.sync.configure(config, token)
                phone.time.now += 1_000
                val plan = phone.sync.preview()
                assertTrue(phone.sync.pull(plan).applied > 0, "phone applied nothing")
                assertEquals(hdr, phone.data.deviceSettings.value(AppSettings.enableHdr))

                phone.time.now += 1_000
                val decoding = !phone.data.deviceSettings.value(AppSettings.enableHardwareDecoding)
                phone.data.deviceSettings.set(AppSettings.enableHardwareDecoding, decoding)
                phone.sync.push()
                tv.time.now += 3_000
                tv.sync.pull(tv.sync.preview())
                assertEquals(decoding, tv.data.deviceSettings.value(AppSettings.enableHardwareDecoding))
            } finally {
                tv.sync.stop(); phone.sync.stop(); tv.data.close(); phone.data.close()
            }
        }
    }
}
