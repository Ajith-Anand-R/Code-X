package com.ctrl.client.core.security

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Computes HMAC-SHA256 authentication signatures for the CodeX challenge-response handshake.
 */
class HmacSigner {

    /**
     * Computes lowercase hex HMAC-SHA256 over `"$nonce:$deviceId"` keyed by [deviceSecret].
     */
    fun signAuthChallenge(deviceSecret: String, nonce: String, deviceId: String): String {
        require(deviceSecret.isNotEmpty()) { "deviceSecret must not be empty" }
        require(nonce.isNotEmpty()) { "nonce must not be empty" }
        require(deviceId.isNotEmpty()) { "deviceId must not be empty" }

        val message = "$nonce:$deviceId"
        val mac = Mac.getInstance(HMAC_SHA256_ALGORITHM)
        val keySpec = SecretKeySpec(deviceSecret.toByteArray(Charsets.UTF_8), HMAC_SHA256_ALGORITHM)
        mac.init(keySpec)
        val digest = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { "%02x".format(it) }
    }

    /**
     * Constant-time verification helper for tests and mutual checks.
     */
    fun verifyAuthHmac(
        deviceSecret: String,
        nonce: String,
        deviceId: String,
        candidateHex: String,
    ): Boolean {
        if (candidateHex.isEmpty()) return false
        val expectedHex = signAuthChallenge(deviceSecret, nonce, deviceId)
        return MessageDigest.isEqual(
            expectedHex.toByteArray(Charsets.UTF_8),
            candidateHex.lowercase().toByteArray(Charsets.UTF_8),
        )
    }

    companion object {
        private const val HMAC_SHA256_ALGORITHM = "HmacSHA256"
    }
}
