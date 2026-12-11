package com.edde746.plezy.settings.backup

import com.edde746.plezy.crypto.cryptoProvider
import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.algorithms.PBKDF2
import dev.whyoleg.cryptography.algorithms.SHA256

/** CommonCrypto's PBKDF2 through the shared provider. */
internal actual suspend fun pbkdf2HmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray =
    cryptoProvider.get(PBKDF2).secretDerivation(SHA256, iterations, length.bytes, salt).deriveSecretToByteArray(password)
