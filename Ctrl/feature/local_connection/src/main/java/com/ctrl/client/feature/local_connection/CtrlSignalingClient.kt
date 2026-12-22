package com.ctrl.client.feature.local_connection

import com.ctrl.client.core.model.ClientConnectionState
import com.ctrl.client.core.model.QrPairingPayload
import com.ctrl.client.core.model.SignalingMessage
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Contract for the pinned WSS signaling client communicating with CodeX Admin.
 */
interface CtrlSignalingClient {
    val connectionState: StateFlow<ClientConnectionState>
    val incomingMessages: SharedFlow<SignalingMessage>
    val activeEndpoint: StateFlow<Pair<String, Int>?>

    /**
     * Performs a one-time pairing handshake against the endpoint in [payload].
     */
    suspend fun pairWithAdmin(
        payload: QrPairingPayload,
        deviceId: String,
        deviceName: String,
        model: String,
    ): Result<SignalingMessage.PairAccepted>

    /**
     * Connects (and auto-reconnects on transient failure) to a previously paired CodeX Admin.
     */
    fun connect(
        host: String,
        port: Int,
        certFingerprint: String,
        deviceId: String,
        deviceName: String,
        deviceSecret: String,
        adminId: String,
    )

    /**
     * Disconnects cleanly and halts automatic reconnection and NSD discovery.
     */
    fun disconnect(clearSession: Boolean = false)

    fun send(message: SignalingMessage): Boolean

    fun sendSessionReady(screenWidth: Int, screenHeight: Int): Boolean =
        send(SignalingMessage.SessionReady(screenWidth = screenWidth, screenHeight = screenHeight))

    fun sendSessionStopped(reason: String = ""): Boolean =
        send(SignalingMessage.SessionStopped(reason = reason))

    fun sendSdpOffer(sdp: String): Boolean =
        send(SignalingMessage.SdpOffer(sdp = sdp))

    fun sendIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String): Boolean =
        send(
            SignalingMessage.IceCandidateMsg(
                sdpMid = sdpMid,
                sdpMLineIndex = sdpMLineIndex,
                candidate = candidate
            )
        )
}
