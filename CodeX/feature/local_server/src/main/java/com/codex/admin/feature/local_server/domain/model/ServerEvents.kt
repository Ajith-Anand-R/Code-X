package com.codex.admin.feature.local_server.domain.model

import com.codex.admin.core.model.SignalingMessage

/**
 * Emitted when an authenticated Ctrl client sends a session or WebRTC signaling message.
 */
data class DeviceSignalingEvent(
    val deviceId: String,
    val message: SignalingMessage,
)

/**
 * Active one-time pairing token with an expiration timestamp.
 */
data class PairingTokenSession(
    val token: String,
    val expiresAtEpochMs: Long,
)

/**
 * Ephemeral connection & capture runtime state for a paired Ctrl device.
 */
data class DeviceRuntimeState(
    val isOnline: Boolean = false,
    val isSessionReady: Boolean = false,
    val isStreaming: Boolean = false,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val lastSeenEpochMs: Long = 0L,
)
