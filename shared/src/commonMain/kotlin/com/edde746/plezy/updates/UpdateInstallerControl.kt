package com.edde746.plezy.updates

/** The small, platform-neutral surface the paired remote uses for an APK-style installer. */
data class UpdateStatus(val currentVersion: String, val latestVersion: String? = null, val available: Boolean)

interface UpdateInstallerControl {
    suspend fun updateStatus(): UpdateStatus
    suspend fun installUpdate(): UpdateStatus
}
