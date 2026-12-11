package com.edde746.plezy.settings.sync

import com.edde746.plezy.servers.LibraryLockStore
import com.edde746.plezy.servers.LockGate

/** Reads and applies the PIN-lock gates that may travel through settings sync. */
interface SyncLockGates {
    /** Returns the current encoded gate choices. */
    suspend fun current(): List<String>

    /** Applies encoded gate choices and returns whether the lock allowed it. */
    suspend fun apply(gates: List<String>): Boolean
}

/** Production bridge which keeps gate mutations behind [LibraryLockStore]'s open-lock checks. */
class LibraryLockSyncGates(private val locks: LibraryLockStore) : SyncLockGates {
    override suspend fun current(): List<String> =
        locks.snapshot().config.gates
            .filterKeys { !it.alwaysOn }
            .map { (gate, on) -> "${gate.name}=${if (on) "on" else "off"}" }
            .sorted()

    /** Through [LibraryLockStore.applySyncedGates]: refused while the lock is set up and closed, never an alwaysOn gate. */
    override suspend fun apply(gates: List<String>): Boolean {
        val choices = gates.mapNotNull { encoded ->
            val parts = encoded.split('=', limit = 2)
            val gate = LockGate.entries.firstOrNull { it.name == parts[0] } ?: return@mapNotNull null
            if (parts.size != 2 || gate.alwaysOn) null else gate to (parts[1] == "on")
        }.toMap()
        return locks.applySyncedGates(choices)
    }
}
