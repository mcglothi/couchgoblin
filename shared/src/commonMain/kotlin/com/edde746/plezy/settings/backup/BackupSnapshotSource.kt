package com.edde746.plezy.settings.backup

/** Fork: provides the unencrypted, settings-only snapshot to the remote-control endpoint. */
internal fun interface BackupSnapshotSource {
    /** Creates a settings-only snapshot. It never includes sign-ins or destination credentials. */
    suspend fun settingsOnly(): ByteArray
}
