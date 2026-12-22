package com.ctrl.client.feature.webrtc_sender

/**
 * High-level WebRTC transmission state for the Ctrl sender pipeline.
 */
enum class WebRtcConnectionState {
    IDLE,
    CONNECTING,
    CONNECTED,
    DISCONNECTED,
    FAILED,
}

/**
 * Outgoing signaling and lifecycle events produced by [WebRtcSenderClient].
 */
sealed interface WebRtcSenderEvent {
    data class SdpOfferCreated(val sdp: String) : WebRtcSenderEvent
    data class IceCandidateGenerated(
        val sdpMid: String,
        val sdpMLineIndex: Int,
        val candidate: String,
    ) : WebRtcSenderEvent
    data class ConnectionStateChanged(val state: WebRtcConnectionState) : WebRtcSenderEvent
    data class Error(val message: String) : WebRtcSenderEvent
}
