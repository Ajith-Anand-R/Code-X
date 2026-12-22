package com.codex.admin.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cryptographic helper for generating 32-byte pairing tokens, nonces, and device secrets,
 * and computing/verifying HMAC-SHA256 signatures in constant time.
 */
@Singleton
class HmacAuthHelper @Inject constructor() {

    private val secureRandom = SecureRandom()

    fun generateSecretHex(byteLength: Int = DEFAULT_SECRET_BYTES): String =
        randomBytesHex(byteLength)

    fun generateTokenHex(byteLength: Int = DEFAULT_SECRET_BYTES): String =
        randomBytesHex(byteLength)

    fun generateNonceHex(byteLength: Int = DEFAULT_SECRET_BYTES): String =
        randomBytesHex(byteLength)

    fun computeHmacSha256Hex(secret: String, message: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        val keySpec = SecretKeySpec(secret.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM)
        mac.init(keySpec)
        val raw = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return raw.joinToString(separator = "") { "%02x".format(it) }
    }

    fun verifyHmacSha256Hex(
        secret: String,
        message: String,
        expectedHmacHex: String,
    ): Boolean {
        if (secret.isEmpty() || expectedHmacHex.isEmpty()) return false
        val computed = computeHmacSha256Hex(secret, message)
        return constantTimeEquals(computed, expectedHmacHex.lowercase(Locale.US))
    }

    /**
     * Verifies Ctrl's AuthResponse signature over `"$nonce:$deviceId"`.
     */
    fun verifyAuthHmac(
        deviceSecret: String,
        nonce: String,
        deviceId: String,
        receivedHmacHex: String,
    ): Boolean = verifyHmacSha256Hex(
        secret = deviceSecret,
        message = "$nonce:$deviceId",
        expectedHmacHex = receivedHmacHex,
    )

    fun constantTimeEquals(first: String, second: String): Boolean {
        val a = first.toByteArray(Charsets.UTF_8)
        val b = second.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(a, b)
    }

    private fun randomBytesHex(byteLength: Int): String {
        require(byteLength > 0) { "byteLength must be positive" }
        val bytes = ByteArray(byteLength).also { secureRandom.nextBytes(it) }
        return bytes.joinToString(separator = "") { "%02x".format(it) }
    }

    companion object {
        const val DEFAULT_SECRET_BYTES = 32
        private const val HMAC_ALGORITHM = "HmacSHA256"
    }
}
