package com.codex.admin.feature.webrtc_receiver.data

import android.content.Context
import com.codex.admin.core.model.StreamQualityMetrics
import com.codex.admin.feature.webrtc_receiver.domain.model.ViewerConnectionState
import com.codex.admin.feature.webrtc_receiver.domain.telemetry.CandidatePairStatsSnapshot
import com.codex.admin.feature.webrtc_receiver.domain.telemetry.InboundVideoStatsSnapshot
import com.codex.admin.feature.webrtc_receiver.domain.telemetry.StreamQualityCalculator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.DataChannel
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RendererCommon
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Outgoing WebRTC signaling events generated locally by [WebRtcReceiverClient].
 */
sealed interface ReceiverSignalingOutput {
    data class LocalSdpAnswer(val sdp: String) : ReceiverSignalingOutput
    data class LocalIceCandidate(
        val sdpMid: String,
        val sdpMLineIndex: Int,
        val candidate: String,
    ) : ReceiverSignalingOutput
    data class QualityFeedbackSample(
        val rttMs: Long,
        val packetLossPercent: Float,
    ) : ReceiverSignalingOutput
}

/**
 * WebRTC receive-only client configured for low-latency LAN screen mirroring:
 * - Empty `iceServers` list (host LAN candidates only, zero STUN/TURN internet dependencies)
 * - Hardware video decoding with software decoder fallback
 * - Continuous 2-second `getStats` telemetry emitting [StreamQualityMetrics]
 */
class WebRtcReceiverClient @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val calculator = StreamQualityCalculator()
    private val stateLock = Any()

    private var eglBase: EglBase? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var attachedRenderer: SurfaceViewRenderer? = null
    private var rendererInitialized = false

    private var hasRemoteDescription = false
    private val pendingIceCandidates = CopyOnWriteArrayList<IceCandidate>()
    private var previousStatsSnapshot: InboundVideoStatsSnapshot? = null
    private var telemetryJob: Job? = null

    private val _connectionState = MutableStateFlow<ViewerConnectionState>(
        ViewerConnectionState.WaitingForDevice,
    )
    val connectionState: StateFlow<ViewerConnectionState> = _connectionState.asStateFlow()

    private val _metrics = MutableStateFlow(StreamQualityMetrics())
    val metrics: StateFlow<StreamQualityMetrics> = _metrics.asStateFlow()

    private val _hasFirstFrame = MutableStateFlow(false)
    val hasFirstFrame: StateFlow<Boolean> = _hasFirstFrame.asStateFlow()

    private val _signalingOutput = MutableSharedFlow<ReceiverSignalingOutput>(
        replay = 0,
        extraBufferCapacity = OUTPUT_BUFFER_CAPACITY,
    )
    val signalingOutput: SharedFlow<ReceiverSignalingOutput> = _signalingOutput.asSharedFlow()

    fun attachRenderer(renderer: SurfaceViewRenderer) {
        synchronized(stateLock) {
            if (attachedRenderer === renderer && rendererInitialized) {
                remoteVideoTrack?.addSink(renderer)
                return
            }
            val egl = ensureEglBase()
            renderer.init(
                egl.eglBaseContext,
                object : RendererCommon.RendererEvents {
                    override fun onFirstFrameRendered() {
                        _hasFirstFrame.value = true
                    }

                    override fun onFrameResolutionChanged(
                        videoWidth: Int,
                        videoHeight: Int,
                        rotation: Int,
                    ) {
                        val current = _metrics.value
                        if (current.width == 0 || current.height == 0) {
                            _metrics.value = current.copy(
                                width = videoWidth,
                                height = videoHeight,
                            )
                        }
                    }
                },
            )
            renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            renderer.setEnableHardwareScaler(true)
            renderer.setMirror(false)
            attachedRenderer = renderer
            rendererInitialized = true
            remoteVideoTrack?.addSink(renderer)
        }
    }

    fun detachRenderer(renderer: SurfaceViewRenderer) {
        synchronized(stateLock) {
            runCatching { remoteVideoTrack?.removeSink(renderer) }
            if (attachedRenderer === renderer) {
                attachedRenderer = null
            }
            if (rendererInitialized) {
                runCatching { renderer.release() }
                rendererInitialized = false
            }
        }
    }

    fun handleRemoteOffer(sdp: String) {
        _connectionState.value = ViewerConnectionState.Connecting
        val pc = ensureFreshPeerConnection() ?: run {
            _connectionState.value = ViewerConnectionState.Error("Failed to initialize WebRTC PeerConnection")
            return
        }

        val offer = SessionDescription(SessionDescription.Type.OFFER, sdp)
        pc.setRemoteDescription(
            object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    synchronized(stateLock) {
                        hasRemoteDescription = true
                        val queued = pendingIceCandidates.toList()
                        pendingIceCandidates.clear()
                        queued.forEach { pc.addIceCandidate(it) }
                    }
                    createAndEmitAnswer(pc)
                }

                override fun onSetFailure(error: String?) {
                    _connectionState.value = ViewerConnectionState.Error(
                        error ?: "Failed to apply remote SDP offer",
                    )
                }
            },
            offer,
        )
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        synchronized(stateLock) {
            val pc = peerConnection
            if (pc != null && hasRemoteDescription) {
                pc.addIceCandidate(ice)
            } else {
                pendingIceCandidates.add(ice)
            }
        }
    }

    fun closeConnection() {
        telemetryJob?.cancel()
        telemetryJob = null

        synchronized(stateLock) {
            previousStatsSnapshot = null
            hasRemoteDescription = false
            pendingIceCandidates.clear()

            val track = remoteVideoTrack
            val renderer = attachedRenderer
            if (track != null && renderer != null) {
                runCatching { track.removeSink(renderer) }
            }
            runCatching { renderer?.clearImage() }
            remoteVideoTrack = null

            runCatching { peerConnection?.close() }
            runCatching { peerConnection?.dispose() }
            peerConnection = null
        }

        _hasFirstFrame.value = false
        _metrics.value = StreamQualityMetrics()
    }

    fun release() {
        closeConnection()
        synchronized(stateLock) {
            val renderer = attachedRenderer
            if (renderer != null && rendererInitialized) {
                runCatching { renderer.release() }
            }
            attachedRenderer = null
            rendererInitialized = false

            runCatching { peerConnectionFactory?.dispose() }
            peerConnectionFactory = null

            runCatching { eglBase?.release() }
            eglBase = null
        }
        scope.cancel()
    }

    private fun createAndEmitAnswer(pc: PeerConnection) {
        pc.createAnswer(
            object : SimpleSdpObserver() {
                override fun onCreateSuccess(answer: SessionDescription?) {
                    if (answer == null) {
                        _connectionState.value = ViewerConnectionState.Error("Empty SDP answer")
                        return
                    }
                    pc.setLocalDescription(
                        object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                _signalingOutput.tryEmit(
                                    ReceiverSignalingOutput.LocalSdpAnswer(answer.description),
                                )
                            }

                            override fun onSetFailure(error: String?) {
                                _connectionState.value = ViewerConnectionState.Error(
                                    error ?: "Failed to set local SDP answer",
                                )
                            }
                        },
                        answer,
                    )
                }

                override fun onCreateFailure(error: String?) {
                    _connectionState.value = ViewerConnectionState.Error(
                        error ?: "Failed to create SDP answer",
                    )
                }
            },
            MediaConstraints(),
        )
    }

    private fun ensureEglBase(): EglBase {
        eglBase?.let { return it }
        return EglBase.create().also { eglBase = it }
    }

    private fun ensurePeerConnectionFactory(): PeerConnectionFactory {
        peerConnectionFactory?.let { return it }

        if (factoryInitialized.compareAndSet(false, true)) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions
                    .builder(context.applicationContext)
                    .createInitializationOptions(),
            )
        }

        val egl = ensureEglBase()
        val decoderFactory = FallbackVideoDecoderFactory(egl.eglBaseContext)
        return PeerConnectionFactory.builder()
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
            .also { peerConnectionFactory = it }
    }

    private fun ensureFreshPeerConnection(): PeerConnection? {
        closeConnection()
        return synchronized(stateLock) {
            val factory = ensurePeerConnectionFactory()
            val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
            }
            factory.createPeerConnection(rtcConfig, createObserver())?.also { pc ->
                peerConnection = pc
            }
        }
    }

    private fun createObserver(): PeerConnection.Observer = object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit

        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) = Unit

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTING -> {
                    _connectionState.value = ViewerConnectionState.Connecting
                }
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    _connectionState.value = ViewerConnectionState.Streaming
                    startTelemetryLoop()
                }
                PeerConnection.PeerConnectionState.DISCONNECTED -> {
                    telemetryJob?.cancel()
                    _connectionState.value = ViewerConnectionState.Stopped("Peer connection disconnected")
                }
                PeerConnection.PeerConnectionState.FAILED -> {
                    telemetryJob?.cancel()
                    _connectionState.value = ViewerConnectionState.Error("WebRTC LAN connection failed")
                }
                PeerConnection.PeerConnectionState.CLOSED -> {
                    telemetryJob?.cancel()
                }
                else -> Unit
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) = Unit

        override fun onIceCandidate(candidate: IceCandidate?) {
            if (candidate == null) return
            _signalingOutput.tryEmit(
                ReceiverSignalingOutput.LocalIceCandidate(
                    sdpMid = candidate.sdpMid ?: "",
                    sdpMLineIndex = candidate.sdpMLineIndex,
                    candidate = candidate.sdp,
                ),
            )
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

        override fun onAddStream(stream: MediaStream?) {
            val track = stream?.videoTracks?.firstOrNull() ?: return
            attachRemoteVideoTrack(track)
        }

        override fun onRemoveStream(stream: MediaStream?) = Unit

        override fun onDataChannel(dataChannel: DataChannel?) = Unit

        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {
            val track = receiver?.track() as? VideoTrack ?: return
            attachRemoteVideoTrack(track)
        }

        override fun onTrack(transceiver: RtpTransceiver?) {
            val track = transceiver?.receiver?.track() as? VideoTrack ?: return
            attachRemoteVideoTrack(track)
        }
    }

    private fun attachRemoteVideoTrack(track: VideoTrack) {
        synchronized(stateLock) {
            if (remoteVideoTrack === track) return
            val oldTrack = remoteVideoTrack
            val renderer = attachedRenderer
            if (oldTrack != null && renderer != null) {
                runCatching { oldTrack.removeSink(renderer) }
            }
            remoteVideoTrack = track
            if (renderer != null && rendererInitialized) {
                track.addSink(renderer)
            }
        }
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            while (isActive) {
                val pc = synchronized(stateLock) { peerConnection } ?: break
                pc.getStats { report -> processStatsReport(report) }
                delay(TELEMETRY_INTERVAL_MS)
            }
        }
    }

    private fun processStatsReport(report: RTCStatsReport) {
        val inboundStats = report.statsMap.values.firstOrNull { stats ->
            stats.type == "inbound-rtp" &&
                (stats.members["kind"] == "video" || stats.members["mediaType"] == "video")
        } ?: return

        val candidatePair = report.statsMap.values.firstOrNull { stats ->
            stats.type == "candidate-pair" &&
                (stats.members["nominated"] == true || stats.members["state"] == "succeeded")
        }

        val snapshot = InboundVideoStatsSnapshot(
            timestampMs = (report.timestampUs / 1000.0).toLong(),
            bytesReceived = (inboundStats.members["bytesReceived"] as? Number)?.toLong() ?: 0L,
            framesDecoded = (inboundStats.members["framesDecoded"] as? Number)?.toLong() ?: 0L,
            framesPerSecond = (inboundStats.members["framesPerSecond"] as? Number)?.toDouble(),
            frameWidth = (inboundStats.members["frameWidth"] as? Number)?.toInt() ?: 0,
            frameHeight = (inboundStats.members["frameHeight"] as? Number)?.toInt() ?: 0,
            packetsReceived = (inboundStats.members["packetsReceived"] as? Number)?.toLong() ?: 0L,
            packetsLost = (inboundStats.members["packetsLost"] as? Number)?.toLong() ?: 0L,
            jitterSeconds = (inboundStats.members["jitter"] as? Number)?.toDouble() ?: 0.0,
        )

        val pairSnapshot = candidatePair?.let {
            CandidatePairStatsSnapshot(
                currentRoundTripTimeSeconds = (it.members["currentRoundTripTime"] as? Number)?.toDouble(),
            )
        }

        val computed = calculator.computeMetrics(
            current = snapshot,
            previous = previousStatsSnapshot,
            candidatePair = pairSnapshot,
        )
        previousStatsSnapshot = snapshot
        _metrics.value = computed

        _signalingOutput.tryEmit(
            ReceiverSignalingOutput.QualityFeedbackSample(
                rttMs = computed.rttMs,
                packetLossPercent = computed.packetLossPercent,
            ),
        )
    }

    private abstract class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    companion object {
        private const val TELEMETRY_INTERVAL_MS = 2_000L
        private const val OUTPUT_BUFFER_CAPACITY = 32
        private val factoryInitialized = AtomicBoolean(false)
    }
}
