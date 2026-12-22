package com.codex.admin.core.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PinHasherTest {

    private val hasher = PinHasher()

    @Test
    fun `hashPin and verifyPin succeed for valid 4-digit PIN`() {
        val hashed = hasher.hashPin("4829")
        assertTrue(hasher.verifyPin("4829", hashed.saltBase64, hashed.hashBase64))
        assertFalse(hasher.verifyPin("4820", hashed.saltBase64, hashed.hashBase64))
    }

    @Test
    fun `same PIN produces unique salts and hashes`() {
        val first = hasher.hashPin("1357")
        val second = hasher.hashPin("1357")

        assertNotEquals(first.saltBase64, second.saltBase64)
        assertNotEquals(first.hashBase64, second.hashBase64)
        assertEquals(PinHasher.SALT_BYTES, Base64.getDecoder().decode(first.saltBase64).size)
        assertEquals(PinHasher.KEY_LENGTH_BITS / 8, Base64.getDecoder().decode(first.hashBase64).size)
    }

    @Test
    fun `hashPinWithSalt is deterministic for identical salt`() {
        val salt = ByteArray(PinHasher.SALT_BYTES) { it.toByte() }
        val first = hasher.hashPinWithSalt("0000", salt)
        val second = hasher.hashPinWithSalt("0000", salt)
        assertArrayEquals(first, second)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `hashPin rejects non-4-digit PIN`() {
        hasher.hashPin("123")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `hashPin rejects non-numeric PIN`() {
        hasher.hashPin("12a4")
    }

    @Test
    fun `verifyPin safely returns false on invalid inputs`() {
        val hashed = hasher.hashPin("2468")
        assertFalse(hasher.verifyPin("246", hashed.saltBase64, hashed.hashBase64))
        assertFalse(hasher.verifyPin("24680", hashed.saltBase64, hashed.hashBase64))
        assertFalse(hasher.verifyPin("2468", "not-valid-base64!!!", hashed.hashBase64))
        assertFalse(hasher.verifyPin("2468", hashed.saltBase64, ""))
    }
}
