package com.codex.admin.core.security

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Generates, persists, and exposes an offline 2048-bit RSA self-signed X.509 certificate
 * stored in a PKCS12 KeyStore for the local WSS signaling server.
 */
@Singleton
class LocalTlsCertificateManager internal constructor(
    private val storageDir: File,
    private val cryptoManager: CryptoManager,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        cryptoManager: CryptoManager,
    ) : this(
        storageDir = File(context.filesDir, SECURITY_DIR_NAME),
        cryptoManager = cryptoManager,
    )

    private val lock = Any()
    private val secureRandom = SecureRandom()

    @Volatile
    private var cachedBundle: TlsBundle? = null

    fun getSslContext(): SSLContext = getOrCreateBundle().sslContext

    /**
     * Returns the SHA-256 fingerprint of the active X.509 certificate as a 64-char lowercase hex string.
     */
    fun getCertFingerprint(): String = getOrCreateBundle().fingerprintHex

    fun getCertificate(): X509Certificate = getOrCreateBundle().certificate

    fun getKeyStore(): KeyStore = getOrCreateBundle().keyStore

    fun regenerateCertificate(): String = synchronized(lock) {
        val bundle = generateAndPersist()
        cachedBundle = bundle
        bundle.fingerprintHex
    }

    private fun getOrCreateBundle(): TlsBundle {
        cachedBundle?.let { return it }
        return synchronized(lock) {
            cachedBundle?.let { return it }
            val loaded = loadExistingOrNull() ?: generateAndPersist()
            cachedBundle = loaded
            loaded
        }
    }

    private fun loadExistingOrNull(): TlsBundle? {
        val p12File = File(storageDir, KEYSTORE_FILE_NAME)
        val pwdFile = File(storageDir, PASSWORD_FILE_NAME)
        if (!p12File.exists() || !pwdFile.exists()) return null

        return try {
            val passwordChars = cryptoManager.decrypt(pwdFile.readText(Charsets.UTF_8)).toCharArray()
            val keyStore = KeyStore.getInstance(KEYSTORE_TYPE)
            FileInputStream(p12File).use { fis ->
                keyStore.load(fis, passwordChars)
            }
            val cert = keyStore.getCertificate(KEY_ALIAS) as? X509Certificate ?: return null
            buildBundle(keyStore, cert, passwordChars)
        } catch (_: Exception) {
            null
        }
    }

    private fun generateAndPersist(): TlsBundle {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }

        val keyPairGenerator = KeyPairGenerator.getInstance("RSA")
        keyPairGenerator.initialize(RSA_KEY_BITS, secureRandom)
        val keyPair = keyPairGenerator.generateKeyPair()

        val nowMs = System.currentTimeMillis()
        val notBefore = Date(nowMs - CLOCK_SKEW_TOLERANCE_MS)
        val notAfter = Date(nowMs + CERT_VALIDITY_MS)
        val serial = BigInteger(63, secureRandom).add(BigInteger.ONE)
        val subject = X500Name(CERT_SUBJECT_DN)

        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            keyPair.public,
        ).apply {
            addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            addExtension(
                Extension.keyUsage,
                true,
                KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment),
            )
            addExtension(
                Extension.extendedKeyUsage,
                false,
                ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth),
            )
        }

        val signer = JcaContentSignerBuilder(SIGNATURE_ALGORITHM).build(keyPair.private)
        val certificate = JcaX509CertificateConverter().getCertificate(certBuilder.build(signer))

        val passwordString = generateKeystorePassword()
        val passwordChars = passwordString.toCharArray()

        val keyStore = KeyStore.getInstance(KEYSTORE_TYPE).apply {
            load(null, null)
            setKeyEntry(KEY_ALIAS, keyPair.private, passwordChars, arrayOf(certificate))
        }

        val p12File = File(storageDir, KEYSTORE_FILE_NAME)
        val pwdFile = File(storageDir, PASSWORD_FILE_NAME)
        FileOutputStream(p12File).use { fos ->
            keyStore.store(fos, passwordChars)
        }
        pwdFile.writeText(cryptoManager.encrypt(passwordString), Charsets.UTF_8)

        return buildBundle(keyStore, certificate, passwordChars)
    }

    private fun buildBundle(
        keyStore: KeyStore,
        certificate: X509Certificate,
        passwordChars: CharArray,
    ): TlsBundle {
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, passwordChars)
        }
        passwordChars.fill('\u0000')
        val sslContext = SSLContext.getInstance(TLS_PROTOCOL).apply {
            init(kmf.keyManagers, null, secureRandom)
        }
        val fingerprintHex = computeSha256Hex(certificate.encoded)
        return TlsBundle(
            keyStore = keyStore,
            certificate = certificate,
            sslContext = sslContext,
            fingerprintHex = fingerprintHex,
        )
    }

    private fun generateKeystorePassword(): String {
        val bytes = ByteArray(24).also { secureRandom.nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun computeSha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString(separator = "") { "%02x".format(it) }
    }

    private data class TlsBundle(
        val keyStore: KeyStore,
        val certificate: X509Certificate,
        val sslContext: SSLContext,
        val fingerprintHex: String,
    )

    companion object {
        private const val SECURITY_DIR_NAME = "codex_tls"
        private const val KEYSTORE_FILE_NAME = "codex_server.p12"
        private const val PASSWORD_FILE_NAME = "codex_server.pwd"
        private const val KEYSTORE_TYPE = "PKCS12"
        private const val KEY_ALIAS = "codex_wss_server"
        private const val RSA_KEY_BITS = 2048
        private const val SIGNATURE_ALGORITHM = "SHA256WithRSA"
        private const val TLS_PROTOCOL = "TLS"
        private const val CERT_SUBJECT_DN = "CN=CodeX Admin Server, O=CodeX, L=LAN"
        private const val CLOCK_SKEW_TOLERANCE_MS = 24L * 60L * 60L * 1000L
        private const val CERT_VALIDITY_MS = 3650L * 24L * 60L * 60L * 1000L
    }
}
