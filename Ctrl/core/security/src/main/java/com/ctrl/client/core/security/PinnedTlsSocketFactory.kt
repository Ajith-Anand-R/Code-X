package com.ctrl.client.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * TLS primitives configured to pin a single CodeX admin server certificate by SHA-256 fingerprint.
 */
data class PinnedTlsConfig(
    val sslSocketFactory: SSLSocketFactory,
    val trustManager: X509TrustManager,
    val hostnameVerifier: HostnameVerifier,
)

/**
 * Builds an [SSLSocketFactory], [X509TrustManager], and [HostnameVerifier] for OkHttp
 * that pins the exact SHA-256 certificate fingerprint delivered in the QR pairing payload.
 */
class PinnedTlsSocketFactory {

    fun create(expectedSha256Fingerprint: String): PinnedTlsConfig {
        val expectedBytes = parseFingerprintBytes(expectedSha256Fingerprint)
        val trustManager = createTrustManagerFromBytes(expectedBytes)
        val sslSocketFactory = createSSLSocketFactory(trustManager)
        val hostnameVerifier = HostnameVerifier { _, session ->
            val leafCert = try {
                session.peerCertificates.firstOrNull() as? X509Certificate
            } catch (_: SSLPeerUnverifiedException) {
                null
            } ?: return@HostnameVerifier false
            val actualBytes = sha256Bytes(leafCert)
            MessageDigest.isEqual(actualBytes, expectedBytes)
        }
        return PinnedTlsConfig(
            sslSocketFactory = sslSocketFactory,
            trustManager = trustManager,
            hostnameVerifier = hostnameVerifier,
        )
    }

    fun createTrustManager(expectedSha256Fingerprint: String): X509TrustManager =
        createTrustManagerFromBytes(parseFingerprintBytes(expectedSha256Fingerprint))

    fun createSSLSocketFactory(trustManager: X509TrustManager): SSLSocketFactory {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(trustManager), SecureRandom())
        return sslContext.socketFactory
    }

    private fun createTrustManagerFromBytes(expectedBytes: ByteArray): X509TrustManager {
        return object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("Client certificates are not accepted by Ctrl client")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain.isNullOrEmpty()) {
                    throw CertificateException("Server presented an empty certificate chain")
                }
                val leafCert = chain[0]
                val actualBytes = sha256Bytes(leafCert)
                if (!MessageDigest.isEqual(actualBytes, expectedBytes)) {
                    throw CertificateException(
                        "Pinned certificate SHA-256 mismatch: expected=${toHex(expectedBytes)}, actual=${toHex(actualBytes)}"
                    )
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
    }

    companion object {
        private const val SHA256_HEX_LENGTH = 64

        fun sha256Fingerprint(certificate: X509Certificate): String =
            toHex(sha256Bytes(certificate))

        fun normalizeFingerprint(fingerprint: String): String {
            val cleaned = fingerprint
                .replace(":", "")
                .replace(" ", "")
                .trim()
                .lowercase()
            require(cleaned.length == SHA256_HEX_LENGTH && cleaned.all { it in '0'..'9' || it in 'a'..'f' }) {
                "Invalid SHA-256 certificate fingerprint"
            }
            return cleaned
        }

        internal fun parseFingerprintBytes(fingerprint: String): ByteArray {
            val normalized = normalizeFingerprint(fingerprint)
            return ByteArray(SHA256_HEX_LENGTH / 2) { index ->
                val hi = Character.digit(normalized[index * 2], 16)
                val lo = Character.digit(normalized[index * 2 + 1], 16)
                ((hi shl 4) or lo).toByte()
            }
        }

        private fun sha256Bytes(certificate: X509Certificate): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded)

        private fun toHex(bytes: ByteArray): String =
            bytes.joinToString(separator = "") { "%02x".format(it) }
    }
}
