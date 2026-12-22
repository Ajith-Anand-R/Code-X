package com.codex.admin.core.model

import kotlinx.serialization.Serializable

/**
 * Represents a Ctrl client device paired with this CodeX admin workstation.
 */
data class PairedDevice(
    val deviceId: String,
    val deviceName: String,
    val model: String,
    val isOnline: Boolean = false,
    val isSessionReady: Boolean = false,
    val isStreaming: Boolean = false,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val lastSeenEpochMs: Long = 0L,
    val pairedAtEpochMs: Long = 0L,
)

/**
 * JSON payload encoded in the pairing QR code and pairing code string.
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
)

/**
 * Qualitative tier summarizing the current WebRTC stream health.
 */
enum class QualityTier {
    GOOD,
    FAIR,
    POOR,
    UNKNOWN,
}

/**
 * Real-time telemetry metrics captured from the active WebRTC receiver connection.
 */
data class StreamQualityMetrics(
    val fps: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val bitrateKbps: Int = 0,
    val rttMs: Long = 0L,
    val packetLossPercent: Float = 0f,
    val jitterMs: Float = 0f,
    val tier: QualityTier = QualityTier.UNKNOWN,
)

/**
 * Represents a currently active screen-viewing session with a paired Ctrl device.
 */
data class ActiveSession(
    val deviceId: String,
    val deviceName: String,
    val startedAtEpochMs: Long,
    val metrics: StreamQualityMetrics = StreamQualityMetrics(),
)

/**
 * Current status of the local WSS signaling server and NSD advertiser.
 */
data class ServerStatus(
    val isRunning: Boolean = false,
    val hostIp: String = "",
    val port: Int = 8443,
    val serviceName: String = "",
    val certFingerprint: String = "",
)

/**
 * Target video encoding configuration requested by the admin viewer.
 */
data class StreamConfig(
    val maxWidth: Int = 1080,
    val maxHeight: Int = 1920,
    val targetFps: Int = 24,
    val maxBitrateKbps: Int = 3500,
)
