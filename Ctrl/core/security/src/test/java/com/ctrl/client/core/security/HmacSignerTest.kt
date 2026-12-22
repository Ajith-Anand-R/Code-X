package com.ctrl.client.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class HmacSignerTest {

    private val signer = HmacSigner()

    @Test
    fun `signAuthChallenge computes standard RFC 2104 HMAC-SHA256 lowercase hex`() {
        val secret = "super-secret-32-byte-token-value"
        val nonce = "nonce-12345"
        val deviceId = "device-abc-999"

        val actual = signer.signAuthChallenge(secret, nonce, deviceId)

        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        }
        val expected = mac.doFinal("$nonce:$deviceId".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        assertEquals(64, actual.length)
        assertEquals(expected, actual)
        assertTrue(actual.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun `signAuthChallenge changes when nonce, deviceId, or secret differs`() {
        val base = signer.signAuthChallenge("secret-1", "nonce-1", "device-1")
        assertNotEquals(base, signer.signAuthChallenge("secret-2", "nonce-1", "device-1"))
        assertNotEquals(base, signer.signAuthChallenge("secret-1", "nonce-2", "device-1"))
        assertNotEquals(base, signer.signAuthChallenge("secret-1", "nonce-1", "device-2"))
    }

    @Test
    fun `verifyAuthHmac validates matching hex case-insensitively and rejects wrong values`() {
        val sig = signer.signAuthChallenge("secret-key", "n1", "d1")
        assertTrue(signer.verifyAuthHmac("secret-key", "n1", "d1", sig))
        assertTrue(signer.verifyAuthHmac("secret-key", "n1", "d1", sig.uppercase()))
        assertFalse(signer.verifyAuthHmac("secret-key", "n1", "d1", "0".repeat(64)))
        assertFalse(signer.verifyAuthHmac("secret-key", "n1", "d1", ""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `signAuthChallenge rejects blank secret`() {
        signer.signAuthChallenge("", "nonce", "device")
    }
}
