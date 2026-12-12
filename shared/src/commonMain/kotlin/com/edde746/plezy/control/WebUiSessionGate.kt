package com.edde746.plezy.control

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * In-memory second-factor sessions for the web manager.  This intentionally owns no persisted state: restarting the
 * server drops every session.  Password/PIN verification stays in the app layer, so this class cannot log or retain
 * either secret.
 */
class WebUiSessionGate(
    private val mode: suspend () -> String,
    private val verifyPin: suspend (String) -> Boolean,
    private val verifyPassword: suspend (String) -> Boolean,
    private val now: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    private val random: (Int) -> ByteArray = { count -> ByteArray(count).also { Random.Default.nextBytes(it) } },
) {
    private data class Session(val expiresAt: Long)
    private data class Failure(val failures: Int, val nextAt: Long, val lockedUntil: Long)
    private val mutex = Mutex()
    private val sessions = mutableMapOf<String, Session>()
    private val failures = mutableMapOf<String, Failure>()

    suspend fun unlock(clientIp: String, pin: String?, password: String?): Result = mutex.withLock {
        val current = now(); val failure = failures[clientIp]
        if (failure != null && current < failure.lockedUntil) return@withLock Result.Locked((failure.lockedUntil - current + 999) / 1000)
        if (failure != null && current < failure.nextAt) return@withLock Result.Backoff((failure.nextAt - current + 999) / 1000)
        val accepted = when (mode()) {
            "app_pin" -> pin?.let { verifyPin(it) } ?: false
            "password" -> password?.let { verifyPassword(it) } ?: false
            else -> true
        }
        if (!accepted) {
            val count = (failure?.failures ?: 0) + 1
            val lockUntil = if (count >= 10) current + LOCKOUT_MS else 0
            val backoff = if (count >= 5) (1L shl (count - 5).coerceAtMost(6)) * 1_000 else 0
            failures[clientIp] = Failure(count, current + backoff, lockUntil)
            return@withLock if (lockUntil > 0) Result.Locked(LOCKOUT_MS / 1000) else Result.Invalid(backoff / 1000)
        }
        failures.remove(clientIp)
        val token = random(32).joinToString("") { byte -> HEX[(byte.toInt() ushr 4) and 15].toString() + HEX[byte.toInt() and 15] }
        val expiry = current + SESSION_MS
        sessions[token] = Session(expiry)
        Result.Granted(token, expiry)
    }

    suspend fun allows(token: String?): Boolean = mutex.withLock {
        val entry = token?.let(sessions::get) ?: return@withLock false
        if (entry.expiresAt <= now()) { sessions.remove(token); false } else true
    }

    suspend fun revokeAll() = mutex.withLock { sessions.clear() }

    sealed interface Result {
        data class Granted(val session: String, val expiresAt: Long) : Result
        data class Invalid(val retryAfterSeconds: Long) : Result
        data class Backoff(val retryAfterSeconds: Long) : Result
        data class Locked(val retryAfterSeconds: Long) : Result
    }
    private companion object { const val SESSION_MS = 12 * 60 * 60 * 1000L; const val LOCKOUT_MS = 5 * 60 * 1000L; const val HEX = "0123456789abcdef" }
}
