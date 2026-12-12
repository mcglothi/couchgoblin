package com.edde746.plezy.app

import com.edde746.plezy.control.ControlResponse
import com.edde746.plezy.log.Log
import com.edde746.plezy.updates.UpdateStatus
import kotlinx.coroutines.CancellationException

/** The paired remote can inspect or start only the sideloaded APK installer. */
internal class UpdatesControl(private val control: AppControl) {
    private var cached: UpdateStatus? = null

    fun routes(): List<ControlRoute> = listOf(
        ControlRoute("GET", "/updates", "Cached sideloaded app update status without a network check") { status() },
        ControlRoute("POST", "/updates/check", "Checks for a newer sideloaded app release") { check() },
        ControlRoute("POST", "/updates/install", "Downloads and installs the available sideloaded APK", gate = ControlGate.Settings(null)) { install() },
    )

    private fun status(): ControlResponse {
        val current = cached
            ?: control.app.controlPlatform.updateInstaller?.cachedStatus()
            ?: UpdateStatus(control.app.graph.appVersion, latestVersion = null, available = false)
        return ok(statusJson(current))
    }

    private suspend fun check(): ControlResponse {
        val checkedAt = control.app.graph.clock.now().toString()
        val installer = control.app.controlPlatform.updateInstaller
        if (installer == null) {
            val result = UpdateStatus(
                currentVersion = control.app.graph.appVersion,
                latestVersion = null,
                available = false,
                checkedAt = checkedAt,
                error = "This build is updated by its store",
            )
            cached = result
            return ok(statusJson(result))
        }
        val result = try {
            val fresh = installer.updateStatus()
            fresh.copy(checkedAt = fresh.checkedAt ?: checkedAt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, e) { "Remote update check failed" }
            UpdateStatus(
                currentVersion = control.app.graph.appVersion,
                latestVersion = null,
                available = false,
                checkedAt = checkedAt,
                error = e.message?.takeIf { it.isNotBlank() } ?: "Update check failed",
            )
        }
        cached = result
        return ok(statusJson(result))
    }

    private suspend fun install(): ControlResponse {
        val installer = control.app.controlPlatform.updateInstaller
            ?: return ControlResponse.error(409, "This build is updated by its store")
        return try {
            val fresh = installer.installUpdate()
            val result = fresh.copy(checkedAt = fresh.checkedAt ?: control.app.graph.clock.now().toString())
            cached = result
            ok(statusJson(result))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, e) { "Remote update install failed" }
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Update install failed"
            ControlResponse(409, obj("error" to msg).toString())
        }
    }

    private fun statusJson(status: UpdateStatus) = obj(
        "current" to status.currentVersion,
        "latest" to status.latestVersion,
        "available" to status.available,
        "checkedAt" to status.checkedAt,
        "error" to status.error,
    )

    private companion object {
        const val TAG = "updates"
    }
}
