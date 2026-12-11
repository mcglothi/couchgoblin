package com.edde746.plezy.control

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fork: bounds failed bearer-token attempts per literal client IP without retaining clients indefinitely. An attempt is
 * reserved ([tryBegin]) before its token is compared and settled after ([finish]), so concurrent connections from one IP
 * can't all slip past the limit before any of their failures is counted.
 */
class AuthRateLimiter(
    private val maxFailures: Int = 10,
    private val windowMillis: Long = 60_000,
    private val now: () -> Long,
    private val maxClients: Int = 1_024,
) {
    private data class Attempts(val windowStartedAt: Long, val failures: Int, val pending: Int, val lastSeenAt: Long)

    private val attempts = mutableMapOf<String, Attempts>()

    // Connections are served concurrently, possibly on several threads.
    private val lock = Mutex()

    /** Whether [clientIp] may try a token now; when true, call [finish] once the token is checked. */
    suspend fun tryBegin(clientIp: String): Boolean = lock.withLock {
        val current = now()
        prune(current)
        val old = attempts[clientIp] ?: Attempts(current, 0, 0, current)
        if (old.failures + old.pending >= maxFailures) return@withLock false
        attempts[clientIp] = old.copy(pending = old.pending + 1, lastSeenAt = current)
        trimToCapacity()
        true
    }

    /** Settles an attempt [tryBegin] let through: [failed] when its token was missing or wrong. */
    suspend fun finish(clientIp: String, failed: Boolean): Unit = lock.withLock {
        val current = now()
        val old = attempts[clientIp] ?: if (failed) Attempts(current, 0, 1, current) else return@withLock
        val settled = old.copy(failures = old.failures + if (failed) 1 else 0, pending = (old.pending - 1).coerceAtLeast(0), lastSeenAt = current)
        if (settled.failures == 0 && settled.pending == 0) attempts.remove(clientIp) else attempts[clientIp] = settled
    }

    /** Whether [clientIp] is over the limit now (no attempt reserved). */
    suspend fun isBlocked(clientIp: String): Boolean = lock.withLock {
        prune(now())
        attempts[clientIp]?.let { it.failures >= maxFailures } == true
    }

    private fun prune(current: Long) {
        attempts.entries.removeAll { (_, value) -> value.pending == 0 && current - value.windowStartedAt >= windowMillis }
    }

    /** Over capacity, forgets the least recently seen clients that aren't blocked first, so a flood can't free a blocked one. */
    private fun trimToCapacity() {
        while (attempts.size > maxClients) {
            val victim = attempts.entries.filter { it.value.failures < maxFailures }.minByOrNull { it.value.lastSeenAt }
                ?: attempts.entries.minByOrNull { it.value.lastSeenAt }
                ?: return
            attempts.remove(victim.key)
        }
    }
}
