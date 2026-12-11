package com.edde746.plezy.settings.backup

import com.edde746.plezy.crypto.cryptoProvider
import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class Pbkdf2Test {
    private fun hex(value: String) = value.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun matchesTheRfc7914Vectors() = runTest {
        // RFC 7914 section 11: PBKDF2-HMAC-SHA256, 64-byte output (two blocks).
        assertContentEquals(
            hex("55 ac 04 6e 56 e3 08 9f ec 16 91 c2 25 44 b6 05 f9 41 85 21 6d de 04 65 e6 8b 9d 57 c2 0d ac bc 49 ca 9c cc f1 79 b6 45 99 16 64 b3 9d 77 ef 31 7c 71 b8 45 b1 e3 0b d5 09 11 20 41 d3 a1 97 83"),
            pbkdf2HmacSha256("passwd".encodeToByteArray(), "salt".encodeToByteArray(), 1, 64),
        )
        assertContentEquals(
            hex("4d dc d8 f6 0b 98 be 21 83 0c ee 5e f2 27 01 f9 64 1a 44 18 d0 4c 04 14 ae ff 08 87 6b 34 ab 56 a1 d4 25 a1 22 58 33 54 9a db 84 1b 51 c9 b3 17 6a 27 2b de bb a1 d0 78 47 8f 62 b3 97 f3 3c 8d"),
            pbkdf2HmacSha256("Password".encodeToByteArray(), "NaCl".encodeToByteArray(), 80_000, 64),
        )
    }

    @Test
    fun agreesWithTheJcaKeyFactoryTheJvmUsedBefore() = runTest {
        // Keys derived before this function existed (JVM's PBKDF2WithHmacSHA256) must still open: same bytes,
        // including a non-ASCII passphrase and an empty one.
        val salt = ByteArray(16) { it.toByte() }
        for (passphrase in listOf("goblin passphrase", "pässwörd ☕ 合言葉", "")) {
            val expected = cryptoProvider.get(PBKDF2).secretDerivation(SHA256, 1_000, 32.bytes, salt)
                .deriveSecretToByteArray(passphrase.encodeToByteArray())
            assertContentEquals(expected, pbkdf2HmacSha256(passphrase.encodeToByteArray(), salt, 1_000, 32), passphrase)
        }
        assertEquals(20, pbkdf2HmacSha256(byteArrayOf(1), salt, 2, 20).size)
    }
}
