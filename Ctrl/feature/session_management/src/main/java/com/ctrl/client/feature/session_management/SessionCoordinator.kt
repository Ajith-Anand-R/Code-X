package com.ctrl.client.feature.session_management

import android.app.Activity
import android.content.Intent
import com.ctrl.client.core.model.CaptureSessionState
import com.ctrl.client.core.model.ClientConnectionState
import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.core.model.StreamConfig
import com.ctrl.client.feature.device_registration.domain.RegistrationRepository
import com.ctrl.client.feature.local_connection.CtrlSignalingClient
import com.ctrl.client.feature.session_management.ui.SessionCoordinatorState
import com.ctrl.client.feature.webrtc_sender.WebRtcConnectionState
import com.ctrl.client.feature.webrtc_sender.WebRtcSenderEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single source-of-truth coordinator linking:
 * - Paired device credentials ([RegistrationRepository])
 * - Pinned WSS signaling ([CtrlSignalingClient])
 * - Persistent MediaProjection session ([PersistentVirtualDisplayManager] & service)
 * - Hardware WebRTC sender ([WebRtcSenderClient])
 *
 * Enforces zero-reconsent persistence across StartStream / StopStream / disconnects,
 * and zero idle encoding/traffic when paused.
 */
@Singleton
open class SessionCoordinator internal constructor(
    private val registrationRepository: RegistrationRepository,
    private val signalingClient: CtrlSignalingClient,
    private val virtualDisplayManager: CaptureSessionController,
    private val webRtcSenderClient: StreamSenderController,
    private val projectionServiceController: MediaProjectionServiceController,
    private val scope: CoroutineScope,
) {

    @Inject
    constructor(
        registrationRepository: RegistrationRepository,
        signalingClient: CtrlSignalingClient,
        virtualDisplayManager: CaptureSessionController,
        webRtcSenderClient: StreamSenderController,
        projectionServiceController: MediaProjectionServiceController,
    ) : this(
        registrationRepository = registrationRepository,
        signalingClient = signalingClient,
        virtualDisplayManager = virtualDisplayManager,
        webRtcSenderClient = webRtcSenderClient,
        projectionServiceController = projectionServiceController,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    private val _state = MutableStateFlow(SessionCoordinatorState())
    open val state: StateFlow<SessionCoordinatorState> = _state.asStateFlow()

    private var previousCaptureState: CaptureSessionState = CaptureSessionState.Idle
    private var previousConnectionState: ClientConnectionState = ClientConnectionState.Disconnected
    private var lastConnectedAdminId: String? = null

    init {
        observeDeviceAndPairing()
        observeCoreStates()
        observeIncomingSignaling()
        observeWebRtcEvents()
        observeActiveEndpoint()
    }

    private fun observeDeviceAndPairing() {
        scope.launch {
            val deviceId = registrationRepository.getOrCreateDeviceId()
            _state.update { it.copy(deviceId = deviceId) }
        }
        scope.launch {
            registrationRepository.pairedAdminFlow.collect { paired ->
                _state.update { it.copy(pairedAdmin = paired, isPairingLoaded = true) }
                if (paired != null) {
                    if (lastConnectedAdminId != paired.adminId ||
                        signalingClient.connectionState.value is ClientConnectionState.Disconnected
                    ) {
                        connectToPairedAdmin()
                    }
                } else {
                    lastConnectedAdminId = null
                    if (virtualDisplayManager.isProjectionActive || webRtcSenderClient.isStreaming) {
                        stopScreenSharingInternal(sendStoppedSignal = false)
                    }
                    signalingClient.disconnect(clearSession = true)
                }
            }
        }
    }

    private fun observeCoreStates() {
        scope.launch {
            combine(
                signalingClient.connectionState,
                virtualDisplayManager.captureState,
                webRtcSenderClient.connectionState,
            ) { conn, capture, rtc ->
                Triple(conn, capture, rtc)
            }.collect { (conn, capture, rtc) ->
                val wasConnected = previousConnectionState is ClientConnectionState.Connected
                val isConnected = conn is ClientConnectionState.Connected
                val prevCapture = previousCaptureState

                previousConnectionState = conn
                previousCaptureState = capture

                // Dispose WebRTC immediately when WebSocket disconnects, keeping MediaProjection ready!
                if (wasConnected && !isConnected && webRtcSenderClient.isStreaming) {
                    webRtcSenderClient.stopStream()
                }

                // Notify CodeX when MediaProjection transitions to ReadyPaused or reconnects while ReadyPaused.
                val enteredReadyFromInactive = capture is CaptureSessionState.ReadyPaused &&
                    prevCapture !is CaptureSessionState.ReadyPaused &&
                    prevCapture !is CaptureSessionState.Streaming
                val reconnectedWhileReady = isConnected && !wasConnected &&
                    capture is CaptureSessionState.ReadyPaused

                if (isConnected && (enteredReadyFromInactive || reconnectedWhileReady)) {
                    val ready = capture as CaptureSessionState.ReadyPaused
                    signalingClient.sendSessionReady(ready.screenWidth, ready.screenHeight)
                }

                // If projection stopped externally (notification Stop Sharing or Android 15+ OS stop),
                // tear down WebRTC and inform CodeX.
                val stoppedExternally = capture is CaptureSessionState.Stopped &&
                    (prevCapture is CaptureSessionState.ReadyPaused || prevCapture is CaptureSessionState.Streaming)
                if (stoppedExternally) {
                    if (webRtcSenderClient.isStreaming) {
                        webRtcSenderClient.stopStream()
                    }
                    if (isConnected) {
                        signalingClient.sendSessionStopped("Screen sharing stopped")
                    }
                }

                val isAdminViewing = capture is CaptureSessionState.Streaming ||
                    rtc == WebRtcConnectionState.CONNECTED

                val errorText = (conn as? ClientConnectionState.Error)?.message
                _state.update { current ->
                    current.copy(
                        connectionState = conn,
                        captureState = capture,
                        isAdminViewing = isAdminViewing,
                        lastError = if (conn is ClientConnectionState.Connected) null else errorText ?: current.lastError
                    )
                }
            }
        }
    }

    private fun observeIncomingSignaling() {
        scope.launch {
            signalingClient.incomingMessages.collect { message ->
                when (message) {
                    is SignalingMessage.StartStream -> handleStartStream(message)
                    is SignalingMessage.StopStream -> handleStopStream()
                    is SignalingMessage.SdpAnswer -> webRtcSenderClient.onRemoteSdpAnswer(message.sdp)
                    is SignalingMessage.IceCandidateMsg -> webRtcSenderClient.onRemoteIceCandidate(
                        sdpMid = message.sdpMid,
                        sdpMLineIndex = message.sdpMLineIndex,
                        candidate = message.candidate
                    )
                    is SignalingMessage.QualityFeedback -> webRtcSenderClient.onQualityFeedback(message)
                    is SignalingMessage.DeviceUnpaired -> handleRemoteUnpaired(message.reason)
                    else -> Unit
                }
            }
        }
    }

    private fun observeWebRtcEvents() {
        scope.launch {
            webRtcSenderClient.events.collect { event ->
                when (event) {
                    is WebRtcSenderEvent.SdpOfferCreated -> {
                        signalingClient.sendSdpOffer(event.sdp)
                    }
                    is WebRtcSenderEvent.IceCandidateGenerated -> {
                        signalingClient.sendIceCandidate(
                            sdpMid = event.sdpMid,
                            sdpMLineIndex = event.sdpMLineIndex,
                            candidate = event.candidate
                        )
                    }
                    is WebRtcSenderEvent.ConnectionStateChanged -> {
                        if (event.state == WebRtcConnectionState.FAILED) {
                            webRtcSenderClient.stopStream()
                        }
                    }
                    is WebRtcSenderEvent.Error -> {
                        _state.update { it.copy(lastError = event.message) }
                    }
                }
            }
        }
    }

    private fun observeActiveEndpoint() {
        scope.launch {
            signalingClient.activeEndpoint.collect { endpoint ->
                _state.update {
                    it.copy(
                        activeHost = endpoint?.first,
                        activePort = endpoint?.second
                    )
                }
                if (endpoint != null) {
                    registrationRepository.updateEndpoint(endpoint.first, endpoint.second)
                }
            }
        }
    }

    private suspend fun connectToPairedAdmin() {
        val creds = registrationRepository.getStoredCredentials() ?: return
        lastConnectedAdminId = creds.adminInfo.adminId
        signalingClient.connect(
            host = creds.adminInfo.host,
            port = creds.adminInfo.port,
            certFingerprint = creds.adminInfo.certFingerprint,
            deviceId = creds.adminInfo.deviceId,
            deviceName = registrationRepository.getDeviceName(),
            deviceSecret = creds.deviceSecret,
            adminId = creds.adminInfo.adminId
        )
    }

    private fun handleStartStream(message: SignalingMessage.StartStream) {
        if (!virtualDisplayManager.isProjectionActive) {
            signalingClient.sendSessionStopped("Screen sharing has not been started on this device")
            return
        }
        _state.update { it.copy(lastError = null) }
        val config = StreamConfig(
            maxWidth = message.maxWidth,
            maxHeight = message.maxHeight,
            targetFps = message.targetFps,
            maxBitrateKbps = message.maxBitrateKbps
        )
        webRtcSenderClient.startStream(config)
    }

    private fun handleStopStream() {
        // Dispose WebRTC and detach VirtualDisplay surface, keeping MediaProjection ready for reconnect!
        webRtcSenderClient.stopStream()
    }

    private suspend fun handleRemoteUnpaired(reason: String) {
        stopScreenSharingInternal(sendStoppedSignal = false)
        lastConnectedAdminId = null
        signalingClient.disconnect(clearSession = true)
        registrationRepository.clearPairing()
        if (reason.isNotBlank()) {
            _state.update { it.copy(lastError = reason) }
        }
    }

    open fun onBeforeRequestMediaProjection(): Boolean {
        _state.update { it.copy(lastError = null) }
        return virtualDisplayManager.markAwaitingConsent()
    }

    open fun onMediaProjectionConsentResult(resultCode: Int, resultData: Intent?) {
        if (resultCode == Activity.RESULT_OK && resultData != null) {
            projectionServiceController.startProjection(resultCode, resultData)
        } else {
            virtualDisplayManager.markConsentCancelled()
        }
    }

    open fun stopScreenSharing() {
        scope.launch {
            stopScreenSharingInternal(sendStoppedSignal = true)
        }
    }

    open fun reconnectNow() {
        scope.launch {
            _state.update { it.copy(lastError = null) }
            connectToPairedAdmin()
        }
    }

    open fun unpair() {
        scope.launch {
            stopScreenSharingInternal(sendStoppedSignal = true)
            lastConnectedAdminId = null
            signalingClient.disconnect(clearSession = true)
            registrationRepository.clearPairing()
        }
    }

    private fun stopScreenSharingInternal(sendStoppedSignal: Boolean) {
        if (webRtcSenderClient.isStreaming) {
            webRtcSenderClient.stopStream()
        }
        virtualDisplayManager.stopProjection()
        projectionServiceController.stopProjection()
        if (sendStoppedSignal && signalingClient.connectionState.value is ClientConnectionState.Connected) {
            signalingClient.sendSessionStopped("User stopped sharing")
        }
    }
}
