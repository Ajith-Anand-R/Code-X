package com.codex.admin.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Result of hashing a 4-digit admin PIN with a unique random salt.
 */
data class HashedPin(
    val hashBase64: String,
    val saltBase64: String,
)

/**
 * Hashes and verifies 4-digit admin PINs using PBKDF2WithHmacSHA256
 * with 120,000 iterations, a 16-byte SecureRandom salt, and constant-time comparison.
 */
@Singleton
class PinHasher @Inject constructor() {

    private val secureRandom = SecureRandom()

    fun isValidPinFormat(pin: String): Boolean =
        pin.length == PIN_LENGTH && pin.all { it.isDigit() }

    fun hashPin(pin: String): HashedPin {
        require(isValidPinFormat(pin)) { "PIN must be exactly $PIN_LENGTH digits" }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val hash = deriveKey(pin, salt)
        val encoder = Base64.getEncoder()
        return HashedPin(
            hashBase64 = encoder.encodeToString(hash),
            saltBase64 = encoder.encodeToString(salt),
        )
    }

    fun hashPinWithSalt(pin: String, salt: ByteArray): ByteArray {
        require(isValidPinFormat(pin)) { "PIN must be exactly $PIN_LENGTH digits" }
        require(salt.size == SALT_BYTES) { "Salt must be $SALT_BYTES bytes" }
        return deriveKey(pin, salt)
    }

    fun verifyPin(pin: String, saltBase64: String, expectedHashBase64: String): Boolean {
        if (!isValidPinFormat(pin)) return false
        return try {
            val decoder = Base64.getDecoder()
            val salt = decoder.decode(saltBase64)
            val expectedHash = decoder.decode(expectedHashBase64)
            if (salt.size != SALT_BYTES || expectedHash.isEmpty()) return false
            val computedHash = deriveKey(pin, salt)
            MessageDigest.isEqual(computedHash, expectedHash)
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun deriveKey(pin: String, salt: ByteArray): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, ITERATIONS, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(ALGORITHM)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    companion object {
        const val PIN_LENGTH = 4
        const val ITERATIONS = 120_000
        const val SALT_BYTES = 16
        const val KEY_LENGTH_BITS = 256
        const val ALGORITHM = "PBKDF2WithHmacSHA256"
    }
}
