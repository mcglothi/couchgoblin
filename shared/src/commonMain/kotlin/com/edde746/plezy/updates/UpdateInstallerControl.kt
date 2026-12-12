package com.edde746.plezy.updates

/** The small, platform-neutral surface the paired remote uses for an APK-style installer. */
data class UpdateStatus(
    val currentVersion: String,
    val latestVersion: String? = null,
    val available: Boolean,
    val checkedAt: String? = null,
    val error: String? = null,
)

interface UpdateInstallerControl {
    /** Last cached status without making any network request, or null if no check has run yet. */
    fun cachedStatus(): UpdateStatus? = null

    /** Performs a live update check against the release source. */
    suspend fun updateStatus(): UpdateStatus

    /** Downloads and installs the available update. */
    suspend fun installUpdate(): UpdateStatus
}
