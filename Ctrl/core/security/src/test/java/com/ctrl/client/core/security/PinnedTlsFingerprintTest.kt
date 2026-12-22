package com.ctrl.client.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.math.BigInteger
import java.security.MessageDigest
import java.security.Principal
import java.security.PublicKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.security.auth.x500.X500Principal

class PinnedTlsFingerprintTest {

    private val factory = PinnedTlsSocketFactory()

    @Test
    fun `pins exact matching SHA-256 fingerprint and normalizes colon uppercase format`() {
        val cert = FakeX509Certificate(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        val rawFingerprint = PinnedTlsSocketFactory.sha256Fingerprint(cert)
        val formattedFingerprint = rawFingerprint.uppercase().chunked(2).joinToString(":")

        val config = factory.create(formattedFingerprint)
        assertNotNull(config.sslSocketFactory)

        // Should succeed without throwing
        config.trustManager.checkServerTrusted(arrayOf(cert), "RSA")

        // HostnameVerifier verifies leaf peer cert matches pinned SHA-256
        assertTrue(config.hostnameVerifier.verify("192.168.1.99", fakeSslSession(arrayOf(cert))))
    }

    @Test(expected = CertificateException::class)
    fun `rejects mismatched certificate fingerprint`() {
        val expectedCert = FakeX509Certificate(byteArrayOf(1, 2, 3, 4))
        val attackerCert = FakeX509Certificate(byteArrayOf(1, 2, 3, 5))

        val fingerprint = PinnedTlsSocketFactory.sha256Fingerprint(expectedCert)
        val trustManager = factory.createTrustManager(fingerprint)

        trustManager.checkServerTrusted(arrayOf(attackerCert), "RSA")
    }

    @Test(expected = CertificateException::class)
    fun `rejects empty certificate chain`() {
        val cert = FakeX509Certificate(byteArrayOf(9, 8, 7))
        val trustManager = factory.createTrustManager(PinnedTlsSocketFactory.sha256Fingerprint(cert))
        trustManager.checkServerTrusted(emptyArray(), "RSA")
    }

    @Test
    fun `hostnameVerifier returns false for mismatched or missing peer certificate`() {
        val expectedCert = FakeX509Certificate(byteArrayOf(10, 20, 30))
        val otherCert = FakeX509Certificate(byteArrayOf(10, 20, 31))
        val config = factory.create(PinnedTlsSocketFactory.sha256Fingerprint(expectedCert))

        assertFalse(config.hostnameVerifier.verify("192.168.1.50", fakeSslSession(arrayOf(otherCert))))
        assertFalse(config.hostnameVerifier.verify("192.168.1.50", fakeSslSession(emptyArray())))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects malformed fingerprint`() {
        factory.create("not-a-valid-sha256")
    }

    @Test
    fun `sha256Fingerprint matches MessageDigest output`() {
        val derBytes = "sample-der-certificate-bytes".toByteArray()
        val cert = FakeX509Certificate(derBytes)
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(derBytes)
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, PinnedTlsSocketFactory.sha256Fingerprint(cert))
    }

    private class FakeX509Certificate(
        private val derEncoded: ByteArray,
    ) : X509Certificate() {
        override fun getEncoded(): ByteArray = derEncoded.copyOf()
        override fun checkValidity() = Unit
        override fun checkValidity(date: Date?) = Unit
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        override fun getIssuerDN(): Principal = X500Principal("CN=CodeX")
        override fun getSubjectDN(): Principal = X500Principal("CN=CodeX")
        override fun getNotBefore(): Date = Date(0)
        override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
        override fun getTBSCertificate(): ByteArray = derEncoded
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, sigProvider: String?) = Unit
        override fun toString(): String = "FakeX509Certificate"
        override fun getPublicKey(): PublicKey = throw UnsupportedOperationException()
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getNonCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getExtensionValue(oid: String?): ByteArray? = null
    }

    private fun fakeSslSession(
        certs: Array<java.security.cert.Certificate>,
    ): SSLSession = Proxy.newProxyInstance(
        SSLSession::class.java.classLoader,
        arrayOf(SSLSession::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getPeerCertificates" -> {
                if (certs.isEmpty()) throw SSLPeerUnverifiedException("No peer certs")
                certs
            }
            "isValid" -> true
            else -> null
        }
    } as SSLSession
}
