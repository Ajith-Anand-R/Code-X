package com.codex.admin.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HmacAuthHelperTest {

    private val helper = HmacAuthHelper()

    @Test
    fun `generated secrets and tokens are 32-byte lowercase hex and unique`() {
        val secret1 = helper.generateSecretHex()
        val secret2 = helper.generateSecretHex()
        val token = helper.generateTokenHex()
        val nonce = helper.generateNonceHex()

        assertEquals(64, secret1.length)
        assertEquals(64, token.length)
        assertEquals(64, nonce.length)
        assertTrue(secret1.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(secret1, secret2)
    }

    @Test
    fun `computeHmacSha256Hex and verifyHmacSha256Hex validate matching message`() {
        val secret = helper.generateSecretHex()
        val message = "nonce-123:device-abc"
        val hmac = helper.computeHmacSha256Hex(secret, message)

        assertEquals(64, hmac.length)
        assertTrue(helper.verifyHmacSha256Hex(secret, message, hmac))
        assertTrue(helper.verifyHmacSha256Hex(secret, message, hmac.uppercase()))
        assertFalse(helper.verifyHmacSha256Hex(secret, "nonce-123:device-xyz", hmac))
        assertFalse(helper.verifyHmacSha256Hex(helper.generateSecretHex(), message, hmac))
        assertFalse(helper.verifyHmacSha256Hex(secret, message, "0".repeat(64)))
    }

    @Test
    fun `verifyAuthHmac matches nonce colon deviceId payload`() {
        val secret = "super-secret-hex"
        val nonce = "abc123"
        val deviceId = "ctrl-pixel-9"
        val expected = helper.computeHmacSha256Hex(secret, "$nonce:$deviceId")

        assertTrue(helper.verifyAuthHmac(secret, nonce, deviceId, expected))
        assertFalse(helper.verifyAuthHmac(secret, nonce, "other-device", expected))
        assertFalse(helper.verifyAuthHmac("", nonce, deviceId, expected))
    }

    @Test
    fun `constantTimeEquals handles equal and unequal strings`() {
        assertTrue(helper.constantTimeEquals("token-xyz", "token-xyz"))
        assertFalse(helper.constantTimeEquals("token-xyz", "token-xy0"))
        assertFalse(helper.constantTimeEquals("token-xyz", "token-xy"))
    }
}
