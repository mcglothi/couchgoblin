package com.edde746.plezy.settings.backup

import com.edde746.plezy.crypto.cryptoProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Fork: encrypts the optional sign-in bundle in a snapshot with a user supplied passphrase. */
object BackupCrypto {
    const val DEFAULT_ITERATIONS = 600_000
    private const val MIN_ITERATIONS = 100_000
    // An envelope names its own count and is untrusted until its tag checks: bound the work a tampered one can cause.
    private const val MAX_ITERATIONS = 2_000_000
    private const val IV_BYTES = 12
    private const val SALT_BYTES = 16

    /** Creates the versioned AES-256-GCM envelope used in the `secrets` snapshot field. */
    @OptIn(DelicateCryptographyApi::class, ExperimentalEncodingApi::class)
    suspend fun encrypt(plaintext: ByteArray, passphrase: String, iterations: Int = DEFAULT_ITERATIONS, allowWeakIterations: Boolean = false): JsonObject {
        // Tests may deliberately make an envelope cheaply; production callers use [DEFAULT_ITERATIONS]. Decryption
        // still rejects weak envelopes unless its explicit test-only escape hatch is selected.
        require(iterations in (if (allowWeakIterations) 1 else MIN_ITERATIONS)..MAX_ITERATIONS) { "Invalid encryption iteration count" }
        val salt = CryptographyRandom.nextBytes(SALT_BYTES)
        val salt64 = Base64.encode(salt)
        val header = header(iterations, salt64)
        val key = derive(passphrase, salt, iterations)
        try {
            val iv = CryptographyRandom.nextBytes(IV_BYTES)
            val encrypted = aes(key).cipher().encryptWithIv(iv, plaintext, header.encodeToByteArray())
            return buildJsonObject {
                put("v", 1)
                put("kdf", "pbkdf2-sha256")
                put("iterations", iterations)
                put("salt", salt64)
                put("alg", "aes-256-gcm")
                put("ct", Base64.encode(iv + encrypted))
            }
        } finally {
            key.fill(0)
            salt.fill(0)
        }
    }

    /** Opens an envelope, treating malformed or altered data as a wrong passphrase. */
    @OptIn(DelicateCryptographyApi::class, ExperimentalEncodingApi::class)
    suspend fun decrypt(envelope: JsonObject, passphrase: String, allowWeakIterations: Boolean = false): ByteArray {
        val iterations = (envelope["iterations"] as? JsonPrimitive)?.intOrNull ?: throw BackupError.WrongPassphrase()
        if (iterations > MAX_ITERATIONS || (!allowWeakIterations && iterations < MIN_ITERATIONS)) throw BackupError.WrongPassphrase()
        val salt64 = envelope.string("salt") ?: throw BackupError.WrongPassphrase()
        if (envelope.string("kdf") != "pbkdf2-sha256" || envelope.string("alg") != "aes-256-gcm" ||
            (envelope["v"] as? JsonPrimitive)?.intOrNull != 1) throw BackupError.WrongPassphrase()
        val salt = decode(salt64) ?: throw BackupError.WrongPassphrase()
        val payload = decode(envelope.string("ct") ?: "") ?: throw BackupError.WrongPassphrase()
        if (salt.size != SALT_BYTES || payload.size <= IV_BYTES) throw BackupError.WrongPassphrase()
        val key = derive(passphrase, salt, iterations)
        try {
            return aes(key).cipher().decryptWithIv(payload.copyOfRange(0, IV_BYTES), payload.copyOfRange(IV_BYTES, payload.size),
                header(iterations, salt64).encodeToByteArray())
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            throw BackupError.WrongPassphrase()
        } finally {
            key.fill(0)
            salt.fill(0)
            payload.fill(0)
        }
    }

    private suspend fun derive(passphrase: String, salt: ByteArray, iterations: Int): ByteArray =
        cryptoProvider.get(PBKDF2).secretDerivation(SHA256, iterations, AES.Key.Size.B256, salt)
            .deriveSecretToByteArray(passphrase.encodeToByteArray())

    private fun aes(key: ByteArray) = cryptoProvider.get(AES.GCM).keyDecoder()
        .decodeFromByteArrayBlocking(AES.Key.Format.RAW, key)

    private fun header(iterations: Int, salt: String) =
        "couchgoblin-secrets|v=1|kdf=pbkdf2-sha256|iterations=$iterations|salt=$salt|alg=aes-256-gcm"

    @OptIn(ExperimentalEncodingApi::class)
    private fun decode(value: String): ByteArray? = runCatching { Base64.decode(value) }.getOrNull()
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
