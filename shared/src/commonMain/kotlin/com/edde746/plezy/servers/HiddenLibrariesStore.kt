package com.edde746.plezy.servers

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

data class HiddenLibrariesState(
    /**
     * Global keys of the libraries out of sight: the ones the user hid ([chosenKeys]) and, fork, the locked ones not
     * unlocked now ([lockedOutKeys]). What every screen filters by.
     */
    val hiddenLibraryKeys: Set<String> = emptySet(),
    val isInitialized: Boolean = false,
    /** The libraries the user hid themselves: what Manage libraries' switches show and what is stored. */
    val chosenKeys: Set<String> = hiddenLibraryKeys,
    /** Fork: the locked libraries not unlocked now ([LibraryLockStore]). */
    val lockedOutKeys: Set<String> = emptySet(),
)

/**
 * The hidden libraries of one profile ([profileId], or the active profile when null), shared by every screen. Loads
 * eagerly on construction. Fork: with [locks], the locked libraries not unlocked now count as hidden too, so every
 * screen that leaves hidden libraries out leaves them out.
 */
class HiddenLibrariesStore(
    private val preferences: LibraryPreferences,
    val profileId: String? = null,
    scope: CoroutineScope,
    private val locks: LibraryLockStore? = null,
) {
    private val _state = MutableStateFlow(HiddenLibrariesState())
    val state: StateFlow<HiddenLibrariesState> = _state.asStateFlow()

    private var closed = false
    private var chosenLoaded = false

    private val initJob = scope.launch {
        locks?.ensureInitialized()
        refresh()
    }

    init {
        if (locks != null) scope.launch { locks.lockedOutKeys.drop(1).collect { publish(_state.value.chosenKeys) } }
    }

    val isInitialized: Boolean get() = _state.value.isInitialized
    /** Read live: a relock counts here at once, before [state] publishes it. */
    val hiddenLibraryKeys: Set<String>
        get() {
            val published = _state.value
            val locked = locks?.snapshot()?.lockedOutKeys ?: return published.hiddenLibraryKeys
            return if (locked == published.lockedOutKeys) published.hiddenLibraryKeys else published.chosenKeys + locked
        }

    /** Fork: the locked libraries not unlocked now, read live. */
    val lockedOutKeys: Set<String> get() = locks?.snapshot()?.lockedOutKeys ?: _state.value.lockedOutKeys

    /** The libraries the user hid themselves, without the locked ones. */
    val chosenKeys: Set<String> get() = _state.value.chosenKeys

    /** Suspends until the first load from storage finished. */
    suspend fun ensureInitialized() = initJob.join()

    suspend fun hideLibrary(libraryKey: String, checkCurrent: (() -> Unit)? = null) =
        setLibraryHidden(libraryKey, true, checkCurrent)

    suspend fun unhideLibrary(libraryKey: String, checkCurrent: (() -> Unit)? = null) =
        setLibraryHidden(libraryKey, false, checkCurrent)

    /**
     * Persists the new set, then publishes it. [checkCurrent] runs before and after persisting and throws to abort
     * when the profile changed meanwhile.
     */
    suspend fun setLibraryHidden(libraryKey: String, hidden: Boolean, checkCurrent: (() -> Unit)? = null) {
        ensureInitialized()
        if (closed) return
        checkCurrent?.invoke()
        // The user's own set: a locked library is never written into the hidden list.
        val current = chosenKeys
        if ((libraryKey in current) == hidden) return
        val next = if (hidden) current + libraryKey else current - libraryKey
        preferences.setHiddenLibraries(next, profileId)
        if (closed) return
        checkCurrent?.invoke()
        publish(next)
    }

    /** Re-reads the hidden set from storage. */
    suspend fun refresh() {
        val keys = preferences.hiddenLibraries(profileId)
        if (closed) return
        chosenLoaded = true
        publish(keys)
    }

    private fun publish(chosen: Set<String>) {
        if (closed || !chosenLoaded) return
        val locked = locks?.snapshot()?.lockedOutKeys.orEmpty()
        _state.value = HiddenLibrariesState(chosen + locked, isInitialized = true, chosenKeys = chosen, lockedOutKeys = locked)
    }

    /** Stops publishing; later calls are no-ops. */
    fun close() {
        closed = true
    }
}
