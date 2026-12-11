package com.edde746.plezy.settings.backup

import kotlin.time.Instant

/**
 * Fork: snapshot file names carry what a listing shows, so [BackupDestination.list] reads no file:
 * `couchgoblin-<class>-<deviceSlug>-<yyyyMMddTHHmmssZ>.json`. Names a server lists are untrusted: anything that isn't
 * [isValid] is never read, written or deleted.
 */
object SnapshotNames {
    private val VALID = Regex("""[A-Za-z0-9._-]{1,128}\.json""")
    private val PARSE = Regex("""couchgoblin-([a-z]+)-([a-z0-9-]{1,40})-(\d{8}T\d{6}Z)\.json""")

    /** Whether [id] is a safe flat file name: no path separators, no `..`, ends in `.json`. */
    fun isValid(id: String): Boolean = VALID.matches(id) && ".." !in id

    /** Throws [BackupError.Invalid] unless [isValid]. */
    fun requireValid(id: String): String = id.also { if (!isValid(it)) throw BackupError.Invalid("Invalid snapshot name") }

    /** A lowercase slug of [deviceName] for file names; "device" when nothing is left. */
    fun slug(deviceName: String): String = deviceName.lowercase()
        .map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
        .joinToString("")
        .replace(Regex("-+"), "-")
        .trim('-')
        .take(40)
        .trim('-')
        .ifEmpty { "device" }

    /** The file name for a snapshot of [deviceClass] by [deviceName] at [at] (to the second, UTC). */
    fun name(deviceClass: String, deviceName: String, at: Instant): String {
        val iso = at.toString() // 2026-12-10T18:43:05.123Z
        val stamp = iso.substring(0, 19).replace("-", "").replace(":", "") + "Z" // 20261210T184305Z
        return "couchgoblin-$deviceClass-${slug(deviceName)}-$stamp.json"
    }

    /** What [id] says, or null for a file this naming didn't make (it's then not listed). */
    fun parse(id: String, sizeBytes: Long? = null): SnapshotInfo? {
        if (!isValid(id)) return null
        val match = PARSE.matchEntire(id) ?: return null
        val (deviceClass, slug, stamp) = match.destructured
        val iso = "${stamp.substring(0, 4)}-${stamp.substring(4, 6)}-${stamp.substring(6, 8)}T" +
            "${stamp.substring(9, 11)}:${stamp.substring(11, 13)}:${stamp.substring(13, 15)}Z"
        val at = runCatching { Instant.parse(iso) }.getOrNull() ?: return null
        return SnapshotInfo(id, at, slug, deviceClass, sizeBytes)
    }

    /**
     * The snapshots [retention] removes after a write: this device's own ([deviceClass] + slug of [deviceName]) beyond
     * the newest [keep]. Other devices' snapshots in a shared folder are never touched.
     */
    fun pruned(all: List<SnapshotInfo>, deviceClass: String, deviceName: String, keep: Int = 10): List<SnapshotInfo> {
        val mine = slug(deviceName)
        return all.filter { it.deviceClass == deviceClass && it.deviceName == mine }
            .sortedByDescending { it.createdAt }
            .drop(keep)
    }
}
