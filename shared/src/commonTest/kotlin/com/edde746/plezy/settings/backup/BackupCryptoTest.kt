package com.edde746.plezy.settings.backup

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class BackupCryptoTest {
    private val passphrase = "backup passphrase"

    @Test fun roundTripAndRandomSalt() = runTest {
        val first = BackupCrypto.encrypt("tok-FAKE-123".encodeToByteArray(), passphrase, iterations = 1_000, allowWeakIterations = true)
        val second = BackupCrypto.encrypt("tok-FAKE-123".encodeToByteArray(), passphrase, iterations = 1_000, allowWeakIterations = true)

        assertContentEquals("tok-FAKE-123".encodeToByteArray(), BackupCrypto.decrypt(first, passphrase, allowWeakIterations = true))
        assertNotEquals(first["ct"], second["ct"])
    }

    @Test fun alteredDataAndWrongPassphraseAreRejected() = runTest {
        val envelope = BackupCrypto.encrypt("secret".encodeToByteArray(), passphrase, iterations = 1_000, allowWeakIterations = true)
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(envelope, "another password", allowWeakIterations = true) }
        val altered = buildJsonObject { envelope.forEach { (key, value) -> put(key, value) }; put("iterations", JsonPrimitive(1001)) }
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(altered, passphrase, allowWeakIterations = true) }
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(envelope, passphrase) }
    }

    @Test fun tamperedCiphertextAndHeaderAreRejected() = runTest {
        val envelope = BackupCrypto.encrypt("secret".encodeToByteArray(), passphrase, iterations = 100_000)
        val tamperedCt = buildJsonObject { envelope.forEach { (key, value) -> put(key, value) }; put("ct", JsonPrimitive("AAAA")) }
        val tamperedSalt = buildJsonObject { envelope.forEach { (key, value) -> put(key, value) }; put("salt", JsonPrimitive("AAAAAAAAAAAAAAAAAAAAAA==")) }
        val weak = buildJsonObject { envelope.forEach { (key, value) -> put(key, value) }; put("iterations", JsonPrimitive(99_999)) }
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(tamperedCt, passphrase) }
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(tamperedSalt, passphrase) }
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(weak, passphrase) }
    }

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    @Test fun flippedCiphertextBitAndMalformedHeaderAreRejected() = runTest {
        val envelope = BackupCrypto.encrypt("secret".encodeToByteArray(), passphrase, iterations = 1_000, allowWeakIterations = true)
        val bytes = kotlin.io.encoding.Base64.decode((envelope["ct"] as JsonPrimitive).content)
        bytes[bytes.size - 20] = (bytes[bytes.size - 20].toInt() xor 1).toByte()
        val flipped = buildJsonObject { envelope.forEach { (key, value) -> put(key, value) }; put("ct", JsonPrimitive(kotlin.io.encoding.Base64.encode(bytes))) }
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(flipped, passphrase, allowWeakIterations = true) }
        val malformed = buildJsonObject { envelope.forEach { (key, value) -> put(key, value) }; put("iterations", kotlinx.serialization.json.JsonArray(emptyList())) }
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(malformed, passphrase, allowWeakIterations = true) }
        val huge = buildJsonObject { envelope.forEach { (key, value) -> put(key, value) }; put("iterations", JsonPrimitive(50_000_000)) }
        assertFailsWith<BackupError.WrongPassphrase> { BackupCrypto.decrypt(huge, passphrase) }
        assertEquals("secret", BackupCrypto.decrypt(envelope, passphrase, allowWeakIterations = true).decodeToString())
    }
}
