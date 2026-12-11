package com.edde746.plezy.settings.sync

import kotlin.time.Instant

/** Pure three-way merge. An unstamped local edit uses [now], intentionally winning only over an older remote edit. */
object SyncMerge {
    /** Merges [local] and [remote] against [base]. */
    fun merge(
        base: Ledger,
        local: Map<String, LocalEntry>,
        remote: RemoteDoc?,
        now: Instant,
    ): MergePlan {
        val remotePrefs = remote?.prefs.orEmpty()
        val keys = base.entries.keys + local.keys + remotePrefs.keys
        val applies = mutableListOf<Change.Apply>()
        val pushes = mutableListOf<Change.Push>()
        val conflicts = mutableListOf<Conflict>()
        val result = linkedMapOf<String, RemoteEntry>()

        for (key in keys.sorted()) {
            val baseValue = base.entries[key]?.value
            val localValue = local[key]?.value
            // An absent remote key means unchanged from the merge base; an explicit null is a tombstone.
            val remoteValue = if (key in remotePrefs) remotePrefs[key]?.value else baseValue
            val remoteAt = remotePrefs[key]?.modifiedAt ?: Instant.DISTANT_PAST
            val localAt = local[key]?.modifiedAt ?: now
            val localChanged = localValue != baseValue
            val remoteChanged = remoteValue != baseValue
            val chosen: RemoteEntry = when {
                // Unchanged on both sides: keep the agreed entry, or the remote one (a tombstone keeps its own time).
                !remoteChanged && !localChanged -> base.entries[key] ?: remotePrefs[key] ?: RemoteEntry(localValue, localAt)
                remoteChanged && !localChanged -> {
                    applies += Change.Apply(key, localValue, remoteValue, remoteAt)
                    RemoteEntry(remoteValue, remoteAt)
                }
                !remoteChanged && localChanged -> {
                    pushes += Change.Push(key, baseValue, localValue, localAt)
                    RemoteEntry(localValue, localAt)
                }
                localValue == remoteValue -> RemoteEntry(localValue, maxOf(localAt, remoteAt))
                localAt >= remoteAt -> {
                    conflicts += Conflict(key, localValue, localAt, remoteValue, remoteAt, "local")
                    pushes += Change.Push(key, remoteValue, localValue, localAt)
                    RemoteEntry(localValue, localAt)
                }
                else -> {
                    conflicts += Conflict(key, localValue, localAt, remoteValue, remoteAt, "remote")
                    applies += Change.Apply(key, localValue, remoteValue, remoteAt)
                    RemoteEntry(remoteValue, remoteAt)
                }
            }
            result[key] = chosen
        }

        val doc = RemoteDoc(now, remote?.updatedBy ?: "unknown", result)
        return MergePlan(applies, pushes, conflicts, doc, Ledger(result), remote = remote)
    }
}
