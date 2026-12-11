package com.edde746.plezy.settings.backup

/**
 * PBKDF2-HMAC-SHA256 (RFC 8018) of [password] (already UTF-8) over [salt]: [length] bytes.
 *
 * Platform code, not the shared `cryptoProvider`: on Android that provider is Conscrypt alone, which has no PBKDF2
 * key factory, and the JCA's `PBKDF2WithHmacSHA256` only exists from API 26 (minSdk is 25).
 */
internal expect suspend fun pbkdf2HmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray
