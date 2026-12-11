package com.edde746.plezy.settings.sync

import com.edde746.plezy.model.FormFactor
import com.edde746.plezy.settings.export.SettingsBackup
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

/** The display class which owns an independently layered group of visual preferences. */
enum class SyncDeviceClass(val id: String) {
    TV("tv"),
    PHONE("phone"),
    DESKTOP("desktop");

    companion object {
        /** Returns the sync device class for [formFactor]. */
        fun of(formFactor: FormFactor) = when (formFactor) {
            FormFactor.TV -> TV
            FormFactor.HANDHELD -> PHONE
            FormFactor.DESKTOP -> DESKTOP
        }
    }
}

/** Keys whose useful values vary with viewing distance, screen size, or navigation input. */
object SyncKeys {
    // Explicitly: cards, all text scales, density/gaps/car scale, sidebar placement/layout, and Home focus sizing.
    val DEVICE_CLASS_KEYS = setOf(
        "surface_card_sizes",
        "home_card_size",
        "library_density",
        "grid_spacing",
        "automotive_ui_scale",
        "sidebar_position",
        "downloads_in_sidebar",
        "media_manager_sidebar",
        "always_keep_sidebar_open",
        "tv_full_card_layout",
        "home_focus_info_size",
        "home_focus_info_title_size",
        "text_scale_titles",
        "text_scale_headers",
        "text_scale_metadata",
        "text_scale_settings",
        "text_scale_sidebar",
        "text_scale_descriptions",
        "text_scale_cards",
    )

    /** These rows are local security/control-plane state, even when a malformed remote document carries them. */
    val NEVER_SYNC = setOf(
        "library_locks",
        "library_lock_owner",
        "library_lock_app_pin",
        "library_lock_idle_minutes",
        "remote_control_name",
        "remote_control_port",
    )

    /** Whether [key] can appear in a synced settings document. */
    fun allowed(key: String, backup: SettingsBackup): Boolean =
        key == PIN_LOCK_GATES ||
            (backup.isPortable(key) && key !in NEVER_SYNC && !key.startsWith("settings_sync") && !key.startsWith("backup_"))

    const val PIN_LOCK_GATES = "pin_lock_gates"
}

/** Connection and repository coordinates. The access token is deliberately not part of this value. */
data class SyncConfig(
    val provider: String,
    val baseUrl: String? = null,
    val owner: String,
    val repo: String,
    val branch: String = "main",
    val pathPrefix: String = "couchgoblin",
)

/** A file read from the remote Git contents API. */
data class RemoteFile(val bytes: ByteArray, val sha: String)

/** A Git contents API used by settings sync. */
interface GitContents {
    /** Gets [path], or null when it does not exist. */
    suspend fun get(path: String): RemoteFile?

    /** Writes [bytes] to [path] and returns the resulting content SHA. */
    suspend fun put(path: String, bytes: ByteArray, sha: String?, message: String): String

    /**
     * Checks the repository and branch are there and the token reaches them: [SyncError.NotFound] when not (the hosts
     * answer 404 for a private repository the token can't see too), [SyncError.Auth] for a refused token.
     */
    suspend fun checkAccess()
}

/** Signals a remote file update race that should be retried. */
class SyncConflictException : Exception("The remote settings file changed; retry the sync")

/** A settings sync failure safe to present to the caller. */
sealed class SyncError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** Git-host authentication failed. */
    class Auth : SyncError("Git host authentication failed")

    /** The configured Git repository does not exist or is inaccessible. */
    class NotFound : SyncError("Git repository was not found")

    /** The Git host could not be reached. */
    class Network(cause: Throwable) : SyncError("Could not reach the Git host", cause)

    /** A concurrent remote settings update could not be reconciled. */
    class Conflict : SyncError("Settings changed remotely while syncing")

    /** A sync document or configuration was invalid. */
    class Invalid(message: String) : SyncError(message)
}

/** A remote preference value, or a deletion tombstone, and its modification time. */
data class RemoteEntry(val value: JsonObject?, val modifiedAt: Instant) {
    /** Whether this entry represents a deletion. */
    val deleted get() = value == null
}

/** A decoded remote settings document. */
data class RemoteDoc(
    val updatedAt: Instant,
    val updatedBy: String,
    val prefs: Map<String, RemoteEntry>,
) {
    companion object
}

/** The per-key merge base persisted on this device. */
data class Ledger(val entries: Map<String, RemoteEntry> = emptyMap())

/** A local preference value and, when known, its modification time. */
data class LocalEntry(val value: JsonObject?, val modifiedAt: Instant? = null)

/** A change selected by the three-way merge. */
sealed class Change {
    /** The setting key affected by this change. */
    abstract val key: String

    /** A remote change to apply locally. */
    data class Apply(
        override val key: String,
        val from: JsonObject?,
        val to: JsonObject?,
        val modifiedAt: Instant,
    ) : Change()

    /** A local change to push remotely. */
    data class Push(
        override val key: String,
        val from: JsonObject?,
        val to: JsonObject?,
        val modifiedAt: Instant,
    ) : Change()

    /** A change that cannot be applied locally. */
    data class Blocked(override val key: String, val reason: String) : Change()
}

/** A concurrent local and remote change and the value selected as its winner. */
data class Conflict(
    val key: String,
    val localValue: JsonObject?,
    val localAt: Instant,
    val remoteValue: JsonObject?,
    val remoteAt: Instant,
    val winner: String,
)

/** The result of a pure three-way merge. */
data class MergePlan(
    val applies: List<Change.Apply>,
    val pushes: List<Change.Push>,
    val conflicts: List<Conflict>,
    val merged: RemoteDoc,
    val ledger: Ledger,
    val blocked: List<Change.Blocked> = emptyList(),
    /** The remote the plan was merged against: a pull settles its ledger on it, never on a later fetch. */
    val remote: RemoteDoc? = null,
)

/** The result of applying a pull plan. */
data class PullResult(val applied: Int, val blocked: List<Change.Blocked>)

/** The result of pushing local settings. */
data class PushResult(val pushed: Int, val conflicts: List<Conflict>)
