package com.codex.admin.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.interfaces.RSAPublicKey
import javax.crypto.AEADBadTagException

class LocalTlsCertificateManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `generates 2048-bit RSA cert, SHA-256 fingerprint, SSLContext, and persists across reloads`() {
        val storageDir = tempFolder.newFolder("tls")
        val crypto = InMemoryCryptoManager()

        val manager1 = LocalTlsCertificateManager(storageDir, crypto)
        val cert1 = manager1.getCertificate()
        val fingerprint1 = manager1.getCertFingerprint()
        val sslContext1 = manager1.getSslContext()

        val rsaPubKey = cert1.publicKey as RSAPublicKey
        assertEquals(2048, rsaPubKey.modulus.bitLength())
        assertEquals(64, fingerprint1.length)
        assertTrue(fingerprint1.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotNull(sslContext1.socketFactory)
        assertNotNull(sslContext1.serverSocketFactory)

        // Reload with a fresh manager instance using the same storage directory and crypto key
        val manager2 = LocalTlsCertificateManager(storageDir, crypto)
        val fingerprint2 = manager2.getCertFingerprint()
        val cert2 = manager2.getCertificate()

        assertEquals(fingerprint1, fingerprint2)
        assertEquals(cert1.serialNumber, cert2.serialNumber)
    }

    @Test
    fun `regenerateCertificate replaces persisted cert and fingerprint`() {
        val storageDir = tempFolder.newFolder("tls_regen")
        val crypto = InMemoryCryptoManager()
        val manager = LocalTlsCertificateManager(storageDir, crypto)

        val originalFingerprint = manager.getCertFingerprint()
        val newFingerprint = manager.regenerateCertificate()

        assertNotEquals(originalFingerprint, newFingerprint)
        assertEquals(newFingerprint, manager.getCertFingerprint())

        val reloaded = LocalTlsCertificateManager(storageDir, crypto)
        assertEquals(newFingerprint, reloaded.getCertFingerprint())
    }

    @Test
    fun `inMemoryCryptoManager encrypts and decrypts secrets and detects tampering`() {
        val crypto = InMemoryCryptoManager()
        val secret = "device-secret-9f8e7d6c5b4a"
        val cipher1 = crypto.encrypt(secret)
        val cipher2 = crypto.encrypt(secret)

        assertNotEquals(cipher1, cipher2)
        assertEquals(secret, crypto.decrypt(cipher1))
        assertEquals(secret, crypto.decrypt(cipher2))

        val bytes = crypto.encryptBytes(secret.toByteArray())
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0xFF).toByte()
        var failed = false
        try {
            crypto.decryptBytes(bytes)
        } catch (_: AEADBadTagException) {
            failed = true
        }
        assertTrue(failed)
    }
}
