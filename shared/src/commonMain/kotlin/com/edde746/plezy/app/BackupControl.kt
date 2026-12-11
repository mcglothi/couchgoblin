package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.servers.LockGate
import kotlinx.coroutines.CancellationException

/**
 * Fork: Backup & Sync over the remote API. `GET /backup` is what the "Another CouchGoblin on the LAN" destination reads:
 * a settings-only snapshot, never sign-ins or the PIN, behind the same gate as settings sync.
 */
internal class BackupControl(private val control: AppControl) {
    private val gate = ControlGate.Settings(LockGate.SETTINGS_PROFILES_AND_LOCK)

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/backup", "A settings-only backup snapshot (never sign-ins or the PIN)", gate = gate) { backup() },
    )

    private suspend fun backup(): ControlResponse = try {
        ControlResponse(200, control.app.backupSnapshotSource.settingsOnly().decodeToString())
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ControlResponse.error(500, "Could not create backup")
    }
}
