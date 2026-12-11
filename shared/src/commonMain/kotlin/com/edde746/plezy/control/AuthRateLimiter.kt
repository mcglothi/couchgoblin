package com.edde746.plezy.control

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Bounds failed bearer-token attempts per literal client IP without retaining clients indefinitely. */
class AuthRateLimiter(
    private val maxFailures: Int = 10,
    private val windowMillis: Long = 60_000,
    private val now: () -> Long,
    private val maxClients: Int = 1_024,
) {
    private data class Attempts(val windowStartedAt: Long, val failures: Int, val lastSeenAt: Long)

    private val attempts = mutableMapOf<String, Attempts>()

    // Connections are served concurrently, possibly on several threads.
    private val lock = Mutex()

    suspend fun isBlocked(clientIp: String): Boolean = lock.withLock {
        val current = now()
        prune(current)
        attempts[clientIp]?.failures?.let { it >= maxFailures } == true
    }

    suspend fun recordFailure(clientIp: String): Unit = lock.withLock {
        val current = now()
        prune(current)
        val old = attempts[clientIp]
        attempts[clientIp] = if (old == null) Attempts(current, 1, current) else old.copy(failures = old.failures + 1, lastSeenAt = current)
        trimToCapacity()
    }

    private fun prune(current: Long) {
        attempts.entries.removeAll { (_, value) -> current - value.windowStartedAt >= windowMillis }
    }

    private fun trimToCapacity() {
        while (attempts.size > maxClients) {
            val oldest = attempts.minByOrNull { it.value.lastSeenAt }?.key ?: return
            attempts.remove(oldest)
        }
    }
}
