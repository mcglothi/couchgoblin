package com.edde746.plezy.settings.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * RFC 8018 section 5.2 on one reused `Mac` ("HmacSHA256": Conscrypt on Android at every API level, SunJCE on the JVM).
 * HMAC pads its key with zeros, so an empty password is the same key as a single zero byte, which `SecretKeySpec` accepts.
 */
internal actual suspend fun pbkdf2HmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray =
    withContext(Dispatchers.Default) {
        require(iterations > 0 && length > 0)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (password.isEmpty()) ByteArray(1) else password, "HmacSHA256"))
        val hLen = mac.macLength
        val out = ByteArray(length)
        val u = ByteArray(hLen)
        val t = ByteArray(hLen)
        var block = 1
        var offset = 0
        while (offset < length) {
            mac.update(salt)
            mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
            mac.doFinal(u, 0)
            u.copyInto(t)
            repeat(iterations - 1) {
                mac.update(u)
                mac.doFinal(u, 0)
                for (i in 0 until hLen) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
            }
            val n = minOf(hLen, length - offset)
            t.copyInto(out, offset, 0, n)
            offset += n
            block++
        }
        u.fill(0)
        t.fill(0)
        out
    }
