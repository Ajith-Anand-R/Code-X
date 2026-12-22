package com.ctrl.client.core.model

/**
 * Transport and authentication state of the Ctrl client toward the paired CodeX admin.
 */
sealed interface ClientConnectionState {
    data object Disconnected : ClientConnectionState
    data object Discovering : ClientConnectionState
    data object Connecting : ClientConnectionState
    data object Authenticating : ClientConnectionState
    data object Connected : ClientConnectionState
    data class Error(val message: String) : ClientConnectionState
}

/**
 * Lifecycle state of the persistent MediaProjection capture session.
 */
sealed interface CaptureSessionState {
    data object Idle : CaptureSessionState
    data object AwaitingConsent : CaptureSessionState
    data class ReadyPaused(
        val screenWidth: Int,
        val screenHeight: Int,
    ) : CaptureSessionState
    data class Streaming(
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrateKbps: Int,
    ) : CaptureSessionState
    data object Stopped : CaptureSessionState
}

/**
 * Video encoding targets for screen sharing, prioritizing crisp readable text.
 */
data class StreamConfig(
    val maxWidth: Int = 1080,
    val maxHeight: Int = 1920,
    val targetFps: Int = 24,
    val maxBitrateKbps: Int = 3500,
)
