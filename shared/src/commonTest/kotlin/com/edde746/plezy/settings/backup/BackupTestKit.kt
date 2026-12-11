package com.edde746.plezy.settings.backup

import com.edde746.plezy.arr.ArrConnections
import com.edde746.plezy.data.LocalData
import com.edde746.plezy.data.TestClock
import com.edde746.plezy.data.inMemoryDatabase
import com.edde746.plezy.data.settings.DeviceSettingsRepository
import com.edde746.plezy.data.testData
import com.edde746.plezy.data.connections.ConnectionStore
import com.edde746.plezy.monitoring.ServiceConnections
import com.edde746.plezy.profiles.ProfileConnectionRegistry
import com.edde746.plezy.profiles.ProfileRegistry
import com.edde746.plezy.secrets.MemorySecretStore
import com.edde746.plezy.seerr.SeerrSessionStore
import com.edde746.plezy.settings.sync.SyncLockGates
import kotlin.time.Clock
import kotlin.time.Instant

internal class BackupTestData {
    val time = TestClock()
    val clock = object : Clock { override fun now(): Instant = Instant.fromEpochMilliseconds(time.now) }
    val data: LocalData = testData(time)
    val secrets = MemorySecretStore()
    val connections = ConnectionStore(data, secrets)
    val profiles = ProfileRegistry(data.db)
    val bindings = ProfileConnectionRegistry(data, secrets)
    val seerr = SeerrSessionStore(secrets)
    val gates = TestGates()
    fun arr(id: String) = ArrConnections(secrets, id)
    fun monitoring(id: String) = ServiceConnections(secrets, id)
    fun bundle() = SecretsBundle(connections, profiles, bindings, ::arr, ::monitoring, seerr)
    fun service(keep: Int = 10) = BackupService(data.settingsBackup, data.deviceSettings, gates, bundle(),
        com.edde746.plezy.settings.sync.SyncDeviceClass.TV, { "Test TV" }, "test", "test", clock, iterations = 1_000,
        keep = keep, allowWeakIterations = true)
    fun close() = data.close()
}

internal class TestGates : SyncLockGates {
    var values = emptyList<String>()
    var locked = false
    override suspend fun current(): List<String> = values
    override suspend fun apply(gates: List<String>): Boolean {
        if (locked) return false
        values = gates
        return true
    }
}
