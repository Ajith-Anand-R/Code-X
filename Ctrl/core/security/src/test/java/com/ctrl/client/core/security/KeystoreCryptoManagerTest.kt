package com.ctrl.client.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

class KeystoreCryptoManagerTest {

    private val testSecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cryptoManager = KeystoreCryptoManager { testSecretKey }

    @Test
    fun `encrypt and decrypt roundtrips sensitive deviceSecret and certFingerprint`() {
        val secret = "random-32-byte-secret-hex-value-0123456789abcdef"
        val encrypted1 = cryptoManager.encrypt(secret)
        val encrypted2 = cryptoManager.encrypt(secret)

        assertTrue(encrypted1.startsWith("v1:"))
        assertNotEquals(encrypted1, encrypted2) // Randomized 12-byte GCM IV per encryption
        assertEquals(secret, cryptoManager.decrypt(encrypted1))
        assertEquals(secret, cryptoManager.decrypt(encrypted2))
    }

    @Test(expected = AEADBadTagException::class)
    fun `tampered ciphertext fails GCM authentication tag check`() {
        val encrypted = cryptoManager.encrypt("sensitive-device-secret")
        val chars = encrypted.toCharArray()
        val lastIdx = chars.lastIndex - 2
        chars[lastIdx] = if (chars[lastIdx] == 'A') 'B' else 'A'
        cryptoManager.decrypt(String(chars))
    }
}
