package com.ctrl.client.feature.session_management

import com.ctrl.client.core.model.CaptureSessionState
import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.core.model.StreamConfig
import com.ctrl.client.feature.screen_capture.PersistentVirtualDisplayManager
import com.ctrl.client.feature.webrtc_sender.WebRtcConnectionState
import com.ctrl.client.feature.webrtc_sender.WebRtcSenderClient
import com.ctrl.client.feature.webrtc_sender.WebRtcSenderEvent
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Interface wrapping [PersistentVirtualDisplayManager] so [SessionCoordinator]
 * can be unit-tested cleanly without final-class mocking issues.
 */
interface CaptureSessionController {
    val captureState: StateFlow<CaptureSessionState>
    val isProjectionActive: Boolean

    fun markAwaitingConsent(): Boolean
    fun markConsentCancelled(): Boolean
    fun stopProjection()
}

@Singleton
class PersistentVirtualDisplayAdapter @Inject constructor(
    private val manager: PersistentVirtualDisplayManager,
) : CaptureSessionController {

    override val captureState: StateFlow<CaptureSessionState>
        get() = manager.captureState

    override val isProjectionActive: Boolean
        get() = manager.isProjectionActive

    override fun markAwaitingConsent(): Boolean = manager.markAwaitingConsent()

    override fun markConsentCancelled(): Boolean = manager.markConsentCancelled()

    override fun stopProjection() = manager.stopProjection()
}

/**
 * Interface wrapping [WebRtcSenderClient] so [SessionCoordinator]
 * can be unit-tested cleanly without final-class mocking issues.
 */
interface StreamSenderController {
    val connectionState: StateFlow<WebRtcConnectionState>
    val events: SharedFlow<WebRtcSenderEvent>
    val isStreaming: Boolean

    fun startStream(config: StreamConfig)
    fun onRemoteSdpAnswer(sdp: String)
    fun onRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String)
    fun onQualityFeedback(feedback: SignalingMessage.QualityFeedback)
    fun stopStream()
}

@Singleton
class WebRtcSenderAdapter @Inject constructor(
    private val client: WebRtcSenderClient,
) : StreamSenderController {

    override val connectionState: StateFlow<WebRtcConnectionState>
        get() = client.connectionState

    override val events: SharedFlow<WebRtcSenderEvent>
        get() = client.events

    override val isStreaming: Boolean
        get() = client.isStreaming

    override fun startStream(config: StreamConfig) = client.startStream(config)

    override fun onRemoteSdpAnswer(sdp: String) = client.onRemoteSdpAnswer(sdp)

    override fun onRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) =
        client.onRemoteIceCandidate(sdpMid, sdpMLineIndex, candidate)

    override fun onQualityFeedback(feedback: SignalingMessage.QualityFeedback) =
        client.onQualityFeedback(feedback)

    override fun stopStream() = client.stopStream()
}
