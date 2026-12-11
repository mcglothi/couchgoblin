package com.edde746.plezy.settings.backup

import kotlin.time.Instant

/** Fork: the kinds of place a settings backup can live. The Git repository is [SettingsSync]'s, not a [BackupDestination]. */
enum class DestinationKind(val id: String) {
    /** App-private storage on this device. */
    DEVICE("device"),

    /** A Windows/Samba file share (SMB2/3). Android and desktop only. */
    SMB("smb"),

    /** A WebDAV folder (Nextcloud, ownCloud, a NAS's WebDAV server). */
    WEBDAV("webdav"),

    /** Another CouchGoblin on the network, read through its remote-control API. Read-only: a source for Restore. */
    LAN("lan"),

    /** A private GitHub/Forgejo repository: [com.edde746.plezy.settings.sync.SettingsSync]'s multi-device sync. */
    GIT("git"),
}

/** A snapshot as a destination lists it, without reading it: [id] is what [BackupDestination.read] takes. */
data class SnapshotInfo(
    val id: String,
    val createdAt: Instant,
    /** The device that wrote it, as [BackupSnapshot.deviceName] named it; "" when unknown. */
    val deviceName: String,
    /** [com.edde746.plezy.settings.sync.SyncDeviceClass.id] of the device that wrote it. */
    val deviceClass: String,
    val sizeBytes: Long? = null,
)

/**
 * Fork: one place settings snapshots are kept. A snapshot is the bytes of one [BackupSnapshot] file; a destination
 * knows nothing about their content. Every failure is a [BackupError].
 */
interface BackupDestination {
    val kind: DestinationKind

    /** Whether [write] and [delete] work here; false for a source that only offers snapshots ([DestinationKind.LAN]). */
    val writable: Boolean get() = true

    /** Reaches the destination and checks it can be listed (and written, when [writable]); throws [BackupError]. */
    suspend fun check()

    /** The snapshots kept here, newest first. */
    suspend fun list(): List<SnapshotInfo>

    /** The bytes of snapshot [id]. */
    suspend fun read(id: String): ByteArray

    /** Stores [bytes] as [info] (its id is the file name) and returns the stored snapshot's info. */
    suspend fun write(info: SnapshotInfo, bytes: ByteArray): SnapshotInfo

    /** Removes snapshot [id]; a missing one is not an error. */
    suspend fun delete(id: String)
}

/** A backup failure safe to show the user. Never carries a password, token or key in its message. */
sealed class BackupError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The destination refused the credentials. */
    class Auth : BackupError("The destination refused the user name or password")

    /** The folder, share or device was not found. */
    class NotFound(what: String = "") : BackupError("Not found${if (what.isEmpty()) "" else ": $what"}")

    /** The destination could not be reached. */
    class Network(cause: Throwable? = null) : BackupError("Could not reach the destination", cause)

    /** The destination is read-only or full. */
    class NotWritable : BackupError("The destination can't be written to")

    /** A snapshot or a configuration is invalid. */
    class Invalid(message: String) : BackupError(message)

    /** The passphrase does not open the snapshot's encrypted sign-ins (or the data was altered). */
    class WrongPassphrase : BackupError("Wrong passphrase, or the backup was altered")

    /** This kind of destination isn't available on this platform (SMB on Apple). */
    class Unsupported : BackupError("Not available on this device")
}
