package com.edde746.plezy.presentation.ambient

import com.edde746.plezy.model.MediaItem
import com.edde746.plezy.presentation.home.DiscoverState

/** Fork: use only the current profile's existing home data, without a second discovery request or artwork cache. */
fun ambientItems(home: DiscoverState): List<MediaItem> =
    (home.onDeck.asSequence() + home.hubs.asSequence().filter { hub ->
        val id = (hub.identifier ?: hub.id).lowercase()
        id.endsWith(".recent") || id == "recent" || "recentlyadded" in id
    }.flatMap { it.items.asSequence() })
        .filter { it.heroBackdropPaths.isNotEmpty() }
        .distinctBy { it.serverId to it.heroBackdropPaths.first() }
        .take(40).toList()

/** Fork: a monotonic idle deadline; eligibility transitions always require a fresh, uninterrupted idle period. */
class AmbientIdle {
    private var lastActivity = 0L
    private var wasEligible = false
    private var previousMinutes = 0
    var showing = false
        private set

    fun update(now: Long, minutes: Int, eligible: Boolean): Boolean {
        val allowed = eligible && minutes in listOf(5, 10, 15, 30)
        if (!allowed || !wasEligible || previousMinutes != minutes) {
            lastActivity = now
            showing = false
        } else if (now - lastActivity >= minutes * 60_000L) {
            showing = true
        }
        wasEligible = allowed
        previousMinutes = minutes
        return showing
    }

    /** True means this entire key press belongs to waking the ambient view. */
    fun activity(now: Long): Boolean {
        val consumed = showing
        showing = false
        lastActivity = now
        return consumed
    }
}
