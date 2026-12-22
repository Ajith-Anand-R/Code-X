package com.codex.admin.feature.webrtc_receiver.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codex.admin.core.model.SignalingMessage
import com.codex.admin.core.model.StreamConfig
import com.codex.admin.feature.local_server.LocalServerController
import com.codex.admin.feature.webrtc_receiver.data.ReceiverSignalingOutput
import com.codex.admin.feature.webrtc_receiver.data.WebRtcReceiverClient
import com.codex.admin.feature.webrtc_receiver.domain.model.StreamViewerUiState
import com.codex.admin.feature.webrtc_receiver.domain.model.ViewerConnectionState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.webrtc.SurfaceViewRenderer
import javax.inject.Inject

/**
 * Coordinates the WebRTC receiver session, local WSS signaling messages, and telemetry
 * for [ScreenViewerScreen].
 */
@HiltViewModel
class ScreenViewerViewModel @Inject constructor(
    private val localServerController: LocalServerController,
    private val webRtcReceiverClient: WebRtcReceiverClient,
) : ViewModel() {

    private val _uiState = MutableStateFlow(StreamViewerUiState())
    val uiState: StateFlow<StreamViewerUiState> = _uiState.asStateFlow()

    private var activeDeviceId: String? = null
    private var lastConfig: StreamConfig = StreamConfig()
    private var hasStoppedSession = false

    init {
        observeReceiverState()
        observeReceiverSignalingOutput()
        observeIncomingSignaling()
        observeDevicePresence()
    }

    fun startViewing(deviceId: String, config: StreamConfig = StreamConfig()) {
        if (activeDeviceId == deviceId && !hasStoppedSession) {
            return
        }
        activeDeviceId = deviceId
        lastConfig = config
        hasStoppedSession = false

        val paired = localServerController.pairedDevices.value.firstOrNull { it.deviceId == deviceId }
        val displayName = paired?.deviceName?.ifBlank { deviceId } ?: deviceId

        _uiState.update {
            it.copy(
                deviceId = deviceId,
                deviceName = displayName,
                connectionState = ViewerConnectionState.WaitingForDevice,
            )
        }

        localServerController.registerViewingSession(deviceId, displayName)
        val started = localServerController.sendStartStream(deviceId, config)
        if (!started) {
            localServerController.unregisterViewingSession(deviceId)
            hasStoppedSession = true
            _uiState.update {
                it.copy(
                    connectionState = ViewerConnectionState.Error(
                        "Device is offline or not connected over LAN",
                    ),
                )
            }
        }
    }

    fun retryConnection() {
        val deviceId = activeDeviceId ?: return
        hasStoppedSession = true
        startViewing(deviceId, lastConfig)
    }

    fun bindRenderer(renderer: SurfaceViewRenderer) {
        webRtcReceiverClient.attachRenderer(renderer)
    }

    fun unbindRenderer(renderer: SurfaceViewRenderer) {
        webRtcReceiverClient.detachRenderer(renderer)
    }

    fun toggleFullscreen() {
        _uiState.update { it.copy(isFullscreen = !it.isFullscreen) }
    }

    fun setFullscreen(enabled: Boolean) {
        _uiState.update { it.copy(isFullscreen = enabled) }
    }

    fun toggleStatsExpanded() {
        _uiState.update { it.copy(isStatsExpanded = !it.isStatsExpanded) }
    }

    fun disconnect(reason: String = "Admin disconnected") {
        val deviceId = activeDeviceId ?: return
        if (!hasStoppedSession) {
            hasStoppedSession = true
            localServerController.sendStopStream(deviceId, reason)
        }
        webRtcReceiverClient.closeConnection()
        _uiState.update {
            it.copy(
                connectionState = ViewerConnectionState.Stopped(reason),
                hasFirstFrame = false,
            )
        }
    }

    private fun observeReceiverState() {
        viewModelScope.launch {
            webRtcReceiverClient.connectionState.collect { clientState ->
                if (!hasStoppedSession) {
                    _uiState.update { it.copy(connectionState = clientState) }
                }
            }
        }
        viewModelScope.launch {
            webRtcReceiverClient.metrics.collect { metrics ->
                _uiState.update { it.copy(metrics = metrics) }
                activeDeviceId?.let { id ->
                    if (!hasStoppedSession) {
                        localServerController.updateSessionMetrics(id, metrics)
                    }
                }
            }
        }
        viewModelScope.launch {
            webRtcReceiverClient.hasFirstFrame.collect { hasFrame ->
                _uiState.update { it.copy(hasFirstFrame = hasFrame) }
            }
        }
    }

    private fun observeReceiverSignalingOutput() {
        viewModelScope.launch {
            webRtcReceiverClient.signalingOutput.collect { output ->
                val deviceId = activeDeviceId ?: return@collect
                if (hasStoppedSession) return@collect
                when (output) {
                    is ReceiverSignalingOutput.LocalSdpAnswer -> {
                        localServerController.sendSdpAnswer(deviceId, output.sdp)
                    }
                    is ReceiverSignalingOutput.LocalIceCandidate -> {
                        localServerController.sendIceCandidate(
                            deviceId = deviceId,
                            sdpMid = output.sdpMid,
                            sdpMLineIndex = output.sdpMLineIndex,
                            candidate = output.candidate,
                        )
                    }
                    is ReceiverSignalingOutput.QualityFeedbackSample -> {
                        localServerController.sendQualityFeedback(
                            deviceId = deviceId,
                            rttMs = output.rttMs,
                            packetLossPercent = output.packetLossPercent,
                        )
                    }
                }
            }
        }
    }

    private fun observeIncomingSignaling() {
        viewModelScope.launch {
            localServerController.incomingEvents.collect { event ->
                val deviceId = activeDeviceId ?: return@collect
                if (event.deviceId != deviceId || hasStoppedSession) return@collect

                when (val msg = event.message) {
                    is SignalingMessage.SdpOffer -> {
                        webRtcReceiverClient.handleRemoteOffer(msg.sdp)
                    }
                    is SignalingMessage.IceCandidateMsg -> {
                        webRtcReceiverClient.addRemoteIceCandidate(
                            sdpMid = msg.sdpMid,
                            sdpMLineIndex = msg.sdpMLineIndex,
                            candidate = msg.candidate,
                        )
                    }
                    is SignalingMessage.SessionStopped -> {
                        hasStoppedSession = true
                        webRtcReceiverClient.closeConnection()
                        localServerController.unregisterViewingSession(deviceId)
                        _uiState.update {
                            it.copy(
                                connectionState = ViewerConnectionState.Stopped(msg.reason),
                                hasFirstFrame = false,
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun observeDevicePresence() {
        viewModelScope.launch {
            localServerController.pairedDevices.collect { devices ->
                val deviceId = activeDeviceId ?: return@collect
                val device = devices.firstOrNull { it.deviceId == deviceId } ?: return@collect
                _uiState.update { it.copy(deviceName = device.deviceName.ifBlank { deviceId }) }

                if (!device.isOnline && !hasStoppedSession) {
                    val current = _uiState.value.connectionState
                    if (current is ViewerConnectionState.WaitingForDevice ||
                        current is ViewerConnectionState.Connecting ||
                        current is ViewerConnectionState.Streaming
                    ) {
                        hasStoppedSession = true
                        webRtcReceiverClient.closeConnection()
                        localServerController.unregisterViewingSession(deviceId)
                        _uiState.update {
                            it.copy(
                                connectionState = ViewerConnectionState.Stopped("Device went offline"),
                                hasFirstFrame = false,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onCleared() {
        val deviceId = activeDeviceId
        if (deviceId != null && !hasStoppedSession) {
            hasStoppedSession = true
            localServerController.sendStopStream(deviceId, "Viewer closed")
        }
        webRtcReceiverClient.release()
        super.onCleared()
    }
}
