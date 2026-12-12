package com.edde746.plezy.app

import com.edde746.plezy.secrets.SecretStore
import com.edde746.plezy.settings.backup.pbkdf2HmacSha256
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** PBKDF2 verifier kept only in the platform secret store; the clear password never enters settings or responses. */
internal class WebUiPassword(private val secrets: SecretStore) {
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun set(password: String) {
        require(password.isNotBlank())
        val salt = CryptographyRandom.nextBytes(16)
        val derived = pbkdf2HmacSha256(password.encodeToByteArray(), salt, ITERATIONS, 32)
        try { secrets.put(KEY, "$ITERATIONS:${Base64.encode(salt)}:${Base64.encode(derived)}".encodeToByteArray()) }
        finally { salt.fill(0); derived.fill(0) }
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun verify(password: String): Boolean {
        val parts = secrets.get(KEY)?.decodeToString()?.split(':', limit = 3) ?: return false
        val iterations = parts.getOrNull(0)?.toIntOrNull() ?: return false
        val salt = runCatching { Base64.decode(parts.getOrNull(1).orEmpty()) }.getOrNull() ?: return false
        val expected = runCatching { Base64.decode(parts.getOrNull(2).orEmpty()) }.getOrNull() ?: return false
        if (iterations !in 100_000..2_000_000 || salt.size != 16 || expected.size != 32) return false
        val actual = pbkdf2HmacSha256(password.encodeToByteArray(), salt, iterations, expected.size)
        return try { constantTimeEquals(actual, expected) } finally { salt.fill(0); expected.fill(0); actual.fill(0) }
    }

    suspend fun clear() = secrets.delete(KEY)

    /** Whether a password verifier exists, without ever reading it into a UI model or response. */
    suspend fun isSet(): Boolean = secrets.get(KEY)?.isNotEmpty() == true
    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        var diff = a.size xor b.size
        for (i in 0 until maxOf(a.size, b.size)) diff = diff or (a.getOrElse(i) { 0 }.toInt() xor b.getOrElse(i) { 0 }.toInt())
        return diff == 0
    }
    private companion object { const val KEY = "web_ui.password_verifier"; const val ITERATIONS = 600_000 }
}
