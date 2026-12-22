package com.ctrl.client.core.model

import kotlinx.serialization.Serializable

/**
 * Payload encoded inside the CodeX admin QR code and copyable pairing string.
 */
@Serializable
data class QrPairingPayload(
    val adminId: String,
    val adminName: String,
    val host: String,
    val port: Int,
    val serviceName: String,
    val certFingerprint: String,
    val pairingToken: String,
    val expiresAtEpochMs: Long,
) {
    fun isExpired(nowEpochMs: Long = System.currentTimeMillis()): Boolean =
        nowEpochMs > expiresAtEpochMs
}

/**
 * Domain representation of the paired CodeX admin workstation.
 */
data class PairedAdminInfo(
    val deviceId: String,
    val adminId: String,
    val adminName: String,
    val host: String,
    val port: Int,
    val serviceName: String,
    val certFingerprint: String,
    val pairedAtEpochMs: Long,
)
