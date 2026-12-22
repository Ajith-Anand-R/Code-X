package com.ctrl.client.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Shared JSON serializer for WebSocket signaling messages and QR pairing payloads.
 */
val SignalingJson: Json = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * Wire protocol messages exchanged over pinned WSS between Ctrl and CodeX.
 */
@Serializable
sealed interface SignalingMessage {

    @Serializable
    @SerialName("PairRequest")
    data class PairRequest(
        val deviceId: String,
        val deviceName: String,
        val model: String,
        val pairingToken: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("PairAccepted")
    data class PairAccepted(
        val adminId: String,
        val adminName: String,
        val deviceSecret: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("PairRejected")
    data class PairRejected(
        val reason: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("AuthChallenge")
    data class AuthChallenge(
        val nonce: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("AuthResponse")
    data class AuthResponse(
        val deviceId: String,
        val deviceName: String,
        val hmacHex: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("AuthOk")
    data class AuthOk(
        val adminId: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("AuthFailed")
    data class AuthFailed(
        val reason: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("SessionReady")
    data class SessionReady(
        val screenWidth: Int,
        val screenHeight: Int,
    ) : SignalingMessage

    @Serializable
    @SerialName("SessionStopped")
    data class SessionStopped(
        val reason: String = "",
    ) : SignalingMessage

    @Serializable
    @SerialName("StartStream")
    data class StartStream(
        val maxWidth: Int = 1080,
        val maxHeight: Int = 1920,
        val targetFps: Int = 24,
        val maxBitrateKbps: Int = 3500,
    ) : SignalingMessage

    @Serializable
    @SerialName("StopStream")
    data class StopStream(
        val reason: String = "",
    ) : SignalingMessage

    @Serializable
    @SerialName("SdpOffer")
    data class SdpOffer(
        val sdp: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("SdpAnswer")
    data class SdpAnswer(
        val sdp: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("IceCandidateMsg")
    data class IceCandidateMsg(
        val sdpMid: String,
        val sdpMLineIndex: Int,
        val candidate: String,
    ) : SignalingMessage

    @Serializable
    @SerialName("QualityFeedback")
    data class QualityFeedback(
        val rttMs: Long,
        val packetLossPercent: Float,
    ) : SignalingMessage

    @Serializable
    @SerialName("DeviceUnpaired")
    data class DeviceUnpaired(
        val reason: String = "",
    ) : SignalingMessage

    @Serializable
    @SerialName("HeartbeatPing")
    data class HeartbeatPing(
        val tsMs: Long,
    ) : SignalingMessage

    @Serializable
    @SerialName("HeartbeatPong")
    data class HeartbeatPong(
        val tsMs: Long,
    ) : SignalingMessage

    companion object {
        fun encode(message: SignalingMessage): String =
            SignalingJson.encodeToString(serializer(), message)

        fun decode(rawJson: String): SignalingMessage =
            SignalingJson.decodeFromString(serializer(), rawJson)
    }
}
