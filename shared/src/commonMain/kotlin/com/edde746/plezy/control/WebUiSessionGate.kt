package com.edde746.plezy.control

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import dev.whyoleg.cryptography.random.CryptographyRandom

/**
 * In-memory second-factor sessions for the web manager.  This intentionally owns no persisted state: restarting the
 * server drops every session.  Password/PIN verification stays in the app layer, so this class cannot log or retain
 * either secret.
 */
class WebUiSessionGate(
    private val mode: suspend () -> String,
    private val verifyPin: suspend (String) -> Boolean,
    private val verifyPassword: suspend (String) -> Boolean,
    /** Whether the TV itself has a PIN. Sensitive routes use that PIN even when the web lock is disabled. */
    private val hasTvPin: suspend () -> Boolean = { false },
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    private val random: (Int) -> ByteArray = CryptographyRandom::nextBytes,
    private val maxSessions: Int = MAX_SESSIONS,
    private val maxFailures: Int = MAX_FAILURES,
) {
    private data class Session(val expiresAt: Long, val tvPinVerified: Boolean)
    private data class Failure(val failures: Int, val nextAt: Long, val lockedUntil: Long, val expiresAt: Long)
    private val mutex = Mutex()
    private val sessions = mutableMapOf<String, Session>()
    private val failures = mutableMapOf<String, Failure>()

    suspend fun unlock(clientIp: String, pin: String?, password: String?): Result = mutex.withLock {
        val current = now(); prune(current); val failure = failures[clientIp]
        if (failure != null && current < failure.lockedUntil) return@withLock Result.Locked((failure.lockedUntil - current + 999) / 1000)
        if (failure != null && current < failure.nextAt) return@withLock Result.Backoff((failure.nextAt - current + 999) / 1000)
        val tvPinSet = hasTvPin()
        val pinVerified = pin?.let { verifyPin(it) } ?: false
        val accepted = when (mode()) {
            "app_pin" -> pinVerified
            // A real TV PIN may always unlock the web UI, but a web password cannot authorize
            // TV-PIN-sensitive routes by itself.
            "password" -> password?.let { verifyPassword(it) } == true || (tvPinSet && pinVerified)
            // A disabled web lock never accepts arbitrary input.  A TV PIN still protects the routes
            // which are intrinsically security-sensitive, so it may mint a short-lived session here.
            "none" -> if (tvPinSet) pinVerified else return@withLock Result.NotRequired
            else -> false
        }
        if (!accepted) {
            val count = (failure?.failures ?: 0) + 1
            val lockUntil = if (count >= 10) current + LOCKOUT_MS else 0
            val backoff = if (count >= 5) (1L shl (count - 5).coerceAtMost(6)) * 1_000 else 0
            failures[clientIp] = Failure(count, current + backoff, lockUntil, current + FAILURE_LIFETIME_MS)
            trimFailures()
            return@withLock if (lockUntil > 0) Result.Locked(LOCKOUT_MS / 1000) else Result.Invalid(backoff / 1000)
        }
        failures.remove(clientIp)
        val token = random(32).joinToString("") { byte -> HEX[(byte.toInt() ushr 4) and 15].toString() + HEX[byte.toInt() and 15] }
        val expiry = current + SESSION_MS
        sessions[token] = Session(expiry, pinVerified)
        trimSessions()
        Result.Granted(token, expiry)
    }

    suspend fun allows(token: String?): Boolean = mutex.withLock {
        prune(now())
        val entry = token?.let(sessions::get) ?: return@withLock false
        if (entry.expiresAt <= now()) { sessions.remove(token); false } else true
    }

    suspend fun revokeAll() = mutex.withLock { sessions.clear() }

    /** A bearer token alone is enough only when neither web nor TV PIN protection is configured. */
    suspend fun requiresSensitiveSession(): Boolean = mode() != "none" || hasTvPin()

    /** A sensitive route accepts a web session only when its real TV PIN was verified, if one exists. */
    suspend fun allowsSensitive(token: String?): Boolean = mutex.withLock {
        prune(now())
        val entry = token?.let(sessions::get) ?: return@withLock false
        entry.expiresAt > now() && (!hasTvPin() || entry.tvPinVerified)
    }

    private fun prune(current: Long) {
        sessions.entries.removeAll { it.value.expiresAt <= current }
        failures.entries.removeAll { it.value.expiresAt <= current }
    }
    private fun trimSessions() {
        while (sessions.size > maxSessions) sessions.entries.minByOrNull { it.value.expiresAt }?.let { sessions.remove(it.key) } ?: return
    }
    private fun trimFailures() {
        while (failures.size > maxFailures) failures.entries.minByOrNull { it.value.expiresAt }?.let { failures.remove(it.key) } ?: return
    }

    sealed interface Result {
        data class Granted(val session: String, val expiresAt: Long) : Result
        data class Invalid(val retryAfterSeconds: Long) : Result
        data class Backoff(val retryAfterSeconds: Long) : Result
        data class Locked(val retryAfterSeconds: Long) : Result
        data object NotRequired : Result
    }
    private companion object {
        const val SESSION_MS = 12 * 60 * 60 * 1000L; const val LOCKOUT_MS = 5 * 60 * 1000L
        const val FAILURE_LIFETIME_MS = 15 * 60 * 1000L; const val MAX_SESSIONS = 256; const val MAX_FAILURES = 1_024
        const val HEX = "0123456789abcdef"
    }
}
