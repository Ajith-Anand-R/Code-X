package com.ctrl.client.feature.webrtc_sender

import android.content.Context
import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.core.model.StreamConfig
import com.ctrl.client.feature.screen_capture.PersistentVirtualDisplayManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.DataChannel
import org.webrtc.EglBase
import org.webrtc.HardwareVideoEncoderFactory
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hardware-accelerated WebRTC video sender for Ctrl screen sharing.
 *
 * Designed for crisp readable UI/text:
 * - Uses [HardwareVideoEncoderFactory] with `enableIntelVp8Encoder = true` and
 *   `enableH264HighProfile = true` backed by a shared [EglBase] context.
 * - Configures [VideoSource] with `isScreencast = true`.
 * - Configures [RtpSender] with `DegradationPreference.MAINTAIN_RESOLUTION`, targeting up to
 *   1080p (1920px max edge, preserving aspect ratio), 15–24 fps, and 1.5–3.5 Mbps adaptive bitrate.
 * - On [stopStream], immediately disposes PeerConnection, VideoTrack, VideoSource, and
 *   SurfaceTextureHelper so idle CPU/RAM/network usage drops to zero, while keeping the underlying
 *   MediaProjection session alive via [PersistentVirtualDisplayManager].
 */
@Singleton
open class WebRtcSenderClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val virtualDisplayManager: PersistentVirtualDisplayManager,
) {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bitrateController = AdaptiveBitrateController()

    private val _events = MutableSharedFlow<WebRtcSenderEvent>(extraBufferCapacity = 64)
    open val events: SharedFlow<WebRtcSenderEvent>
        get() = _events.asSharedFlow()

    private val _connectionState = MutableStateFlow(WebRtcConnectionState.IDLE)
    open val connectionState: StateFlow<WebRtcConnectionState>
        get() = _connectionState.asStateFlow()

    private var sessionGeneration: Long = 0L
    private var activeConfig: StreamConfig = StreamConfig()

    private var eglBase: EglBase? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoCapturer: PersistentVirtualDisplayCapturer? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoSender: RtpSender? = null

    private var isRemoteDescriptionSet: Boolean = false
    private val pendingRemoteIceCandidates = mutableListOf<IceCandidate>()

    private var statsJob: Job? = null
    private var resizeObserverJob: Job? = null

    open val isStreaming: Boolean
        get() = synchronized(lock) { peerConnection != null }

    /**
     * Initializes WebRTC resources, attaches a capture Surface to the existing VirtualDisplay,
     * and creates + emits an SDP Offer via [events].
     */
    open fun startStream(config: StreamConfig = StreamConfig()) {
        if (!virtualDisplayManager.isProjectionActive) {
            _events.tryEmit(
                WebRtcSenderEvent.Error("Cannot start WebRTC stream without an active MediaProjection."),
            )
            return
        }

        // Dispose any leftover session before starting a fresh one.
        stopStreamInternal(notifyDetached = false)

        val generation: Long
        val pc: PeerConnection
        val capturer: PersistentVirtualDisplayCapturer
        val targetSize: CaptureSize
        val initialBitrateTarget: BitrateTarget

        try {
            ensureFactoryInitialized(context)

            val bitrateConfig = AdaptiveBitrateConfig.fromStreamConfig(config)
            bitrateController.reset(bitrateConfig)
            initialBitrateTarget = bitrateController.currentTarget

            val dims = virtualDisplayManager.getScreenDimensions()
            targetSize = ResolutionScaler.computeTargetSize(
                sourceWidth = dims.width,
                sourceHeight = dims.height,
                maxWidth = config.maxWidth,
                maxHeight = config.maxHeight,
            )

            val createdEgl = EglBase.create()
            synchronized(lock) { eglBase = createdEgl }

            val encoderFactory = HardwareVideoEncoderFactory(
                createdEgl.eglBaseContext,
                /* enableIntelVp8Encoder = */ true,
                /* enableH264HighProfile = */ true,
            )

            val createdFactory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(encoderFactory)
                .createPeerConnectionFactory()
            synchronized(lock) { peerConnectionFactory = createdFactory }

            val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                iceTransportsType = PeerConnection.IceTransportsType.ALL
                enableCpuOveruseDetection = false
            }

            synchronized(lock) {
                generation = ++sessionGeneration
                activeConfig = config
                isRemoteDescriptionSet = false
                pendingRemoteIceCandidates.clear()

                val createdPc = createdFactory.createPeerConnection(
                    rtcConfig,
                    createPeerConnectionObserver(generation),
                ) ?: throw IllegalStateException("PeerConnectionFactory.createPeerConnection returned null")
                peerConnection = createdPc

                val createdHelper = SurfaceTextureHelper.create("CtrlCaptureThread", createdEgl.eglBaseContext)
                surfaceTextureHelper = createdHelper

                val createdSource = createdFactory.createVideoSource(/* isScreencast = */ true)
                createdSource.setIsScreencast(true)
                videoSource = createdSource

                val createdCapturer = PersistentVirtualDisplayCapturer(virtualDisplayManager)
                createdCapturer.initialize(createdHelper, context, createdSource.capturerObserver)
                videoCapturer = createdCapturer

                val createdTrack = createdFactory.createVideoTrack(VIDEO_TRACK_ID, createdSource).apply {
                    setEnabled(true)
                }
                videoTrack = createdTrack

                val addedSender = createdPc.addTrack(createdTrack, listOf(MEDIA_STREAM_ID))
                    ?: throw IllegalStateException("PeerConnection.addTrack returned null")
                videoSender = addedSender

                bitrateController.applyToSender(addedSender, initialBitrateTarget)

                pc = createdPc
                capturer = createdCapturer
            }
        } catch (t: Throwable) {
            stopStreamInternal(notifyDetached = true)
            _connectionState.value = WebRtcConnectionState.FAILED
            _events.tryEmit(
                WebRtcSenderEvent.Error(t.message ?: "Failed to initialize WebRTC sender"),
            )
            return
        }

        _connectionState.value = WebRtcConnectionState.CONNECTING

        // Start capturing immediately so frames flow as soon as ICE connects.
        capturer.startCapture(targetSize.width, targetSize.height, initialBitrateTarget.targetFps)
        virtualDisplayManager.notifyStreamingStarted(
            width = targetSize.width,
            height = targetSize.height,
            fps = initialBitrateTarget.targetFps,
            bitrateKbps = initialBitrateTarget.maxBitrateKbps,
        )

        startResizeObserver(generation)
        startStatsPolling(generation)
        createAndSetLocalOffer(pc, generation)
    }

    /**
     * Applies the remote [SessionDescription.Type.ANSWER] SDP sent by CodeX.
     */
    open fun onRemoteSdpAnswer(sdp: String) {
        val pc: PeerConnection
        val generation: Long
        synchronized(lock) {
            pc = peerConnection ?: return
            generation = sessionGeneration
        }
        val answer = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        pc.setRemoteDescription(
            object : SdpObserverAdapter() {
                override fun onSetSuccess() {
                    val queued: List<IceCandidate>
                    val targetPc: PeerConnection?
                    synchronized(lock) {
                        if (generation != sessionGeneration) return
                        isRemoteDescriptionSet = true
                        queued = pendingRemoteIceCandidates.toList()
                        pendingRemoteIceCandidates.clear()
                        targetPc = peerConnection
                    }
                    queued.forEach { targetPc?.addIceCandidate(it) }
                }

                override fun onSetFailure(error: String?) {
                    synchronized(lock) {
                        if (generation != sessionGeneration) return
                    }
                    _events.tryEmit(
                        WebRtcSenderEvent.Error("Failed to set remote SDP answer: ${error.orEmpty()}"),
                    )
                }
            },
            answer,
        )
    }

    /**
     * Adds a remote ICE candidate sent by CodeX, buffering until the remote SDP answer is applied.
     */
    open fun onRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        val iceCandidate = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        val pcToAdd: PeerConnection? = synchronized(lock) {
            val pc = peerConnection ?: return
            if (!isRemoteDescriptionSet) {
                pendingRemoteIceCandidates.add(iceCandidate)
                null
            } else {
                pc
            }
        }
        pcToAdd?.addIceCandidate(iceCandidate)
    }

    /**
     * Applies adaptive bitrate/framerate updates from CodeX's [SignalingMessage.QualityFeedback]
     * without blurring text unless severe packet loss persists.
     */
    open fun onQualityFeedback(feedback: SignalingMessage.QualityFeedback) {
        val sender = synchronized(lock) { videoSender } ?: return
        val target = bitrateController.onQualityFeedback(feedback)
        if (bitrateController.applyToSender(sender, target)) {
            virtualDisplayManager.updateStreamingMetrics(
                fps = target.targetFps,
                bitrateKbps = target.maxBitrateKbps,
            )
        }
    }

    /**
     * Immediately stops WebRTC capture and disposes PeerConnection, VideoTrack, VideoSource,
     * SurfaceTextureHelper, PeerConnectionFactory, and EglBase.
     *
     * Keeps the underlying MediaProjection and VirtualDisplay parked (`surface = null`) so the
     * next [startStream] runs without another OS consent prompt.
     */
    open fun stopStream() {
        stopStreamInternal(notifyDetached = true)
    }

    private fun stopStreamInternal(notifyDetached: Boolean) {
        val capturerToStop: PersistentVirtualDisplayCapturer?
        val trackToDispose: VideoTrack?
        val sourceToDispose: VideoSource?
        val pcToDispose: PeerConnection?
        val factoryToDispose: PeerConnectionFactory?
        val eglToRelease: EglBase?

        synchronized(lock) {
            sessionGeneration++
            statsJob?.cancel()
            statsJob = null
            resizeObserverJob?.cancel()
            resizeObserverJob = null

            isRemoteDescriptionSet = false
            pendingRemoteIceCandidates.clear()

            capturerToStop = videoCapturer
            trackToDispose = videoTrack
            sourceToDispose = videoSource
            pcToDispose = peerConnection
            factoryToDispose = peerConnectionFactory
            eglToRelease = eglBase

            videoCapturer = null
            videoSender = null
            videoTrack = null
            videoSource = null
            surfaceTextureHelper = null
            peerConnection = null
            peerConnectionFactory = null
            eglBase = null
        }

        if (capturerToStop != null) {
            runCatching { capturerToStop.stopCapture() }
            runCatching { capturerToStop.dispose() }
        } else if (notifyDetached && virtualDisplayManager.isProjectionActive) {
            virtualDisplayManager.detachSurface()
        }

        runCatching { trackToDispose?.setEnabled(false) }
        runCatching { trackToDispose?.dispose() }
        runCatching { sourceToDispose?.dispose() }
        runCatching { pcToDispose?.close() }
        runCatching { pcToDispose?.dispose() }
        runCatching { factoryToDispose?.dispose() }
        runCatching { eglToRelease?.release() }

        _connectionState.value = WebRtcConnectionState.IDLE
    }

    private fun createAndSetLocalOffer(pc: PeerConnection, generation: Long) {
        val offerConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
        }

        pc.createOffer(
            object : SdpObserverAdapter() {
                override fun onCreateSuccess(sdp: SessionDescription?) {
                    val offer = sdp ?: return
                    val activePc = synchronized(lock) {
                        if (generation != sessionGeneration) return
                        peerConnection
                    } ?: return

                    activePc.setLocalDescription(
                        object : SdpObserverAdapter() {
                            override fun onSetSuccess() {
                                synchronized(lock) {
                                    if (generation != sessionGeneration) return
                                }
                                _events.tryEmit(WebRtcSenderEvent.SdpOfferCreated(offer.description))
                            }

                            override fun onSetFailure(error: String?) {
                                synchronized(lock) {
                                    if (generation != sessionGeneration) return
                                }
                                _events.tryEmit(
                                    WebRtcSenderEvent.Error(
                                        "Failed to set local SDP offer: ${error.orEmpty()}",
                                    ),
                                )
                            }
                        },
                        offer,
                    )
                }

                override fun onCreateFailure(error: String?) {
                    synchronized(lock) {
                        if (generation != sessionGeneration) return
                    }
                    _events.tryEmit(
                        WebRtcSenderEvent.Error("Failed to create SDP offer: ${error.orEmpty()}"),
                    )
                }
            },
            offerConstraints,
        )
    }

    private fun startResizeObserver(generation: Long) {
        val job = scope.launch {
            virtualDisplayManager.screenDimensions
                .drop(1)
                .collect { dims ->
                    val capturer: PersistentVirtualDisplayCapturer
                    val config: StreamConfig
                    synchronized(lock) {
                        if (generation != sessionGeneration) return@collect
                        capturer = videoCapturer ?: return@collect
                        config = activeConfig
                    }
                    val resized = ResolutionScaler.computeTargetSize(
                        sourceWidth = dims.width,
                        sourceHeight = dims.height,
                        maxWidth = config.maxWidth,
                        maxHeight = config.maxHeight,
                    )
                    val targetFps = bitrateController.currentTarget.targetFps
                    capturer.changeCaptureFormat(resized.width, resized.height, targetFps)
                    virtualDisplayManager.updateStreamingDimensions(resized.width, resized.height)
                }
        }
        synchronized(lock) {
            if (generation == sessionGeneration) {
                resizeObserverJob = job
            } else {
                job.cancel()
            }
        }
    }

    private fun startStatsPolling(generation: Long) {
        val job = scope.launch {
            while (isActive) {
                delay(STATS_POLL_INTERVAL_MS)
                val pc: PeerConnection
                val sender: RtpSender
                synchronized(lock) {
                    if (generation != sessionGeneration) return@launch
                    pc = peerConnection ?: return@launch
                    sender = videoSender ?: return@launch
                }
                pc.getStats { report ->
                    synchronized(lock) {
                        if (generation != sessionGeneration) return@getStats
                    }
                    val target = bitrateController.onRtcStatsReport(report) ?: return@getStats
                    if (bitrateController.applyToSender(sender, target)) {
                        virtualDisplayManager.updateStreamingMetrics(
                            fps = target.targetFps,
                            bitrateKbps = target.maxBitrateKbps,
                        )
                    }
                }
            }
        }
        synchronized(lock) {
            if (generation == sessionGeneration) {
                statsJob = job
            } else {
                job.cancel()
            }
        }
    }

    private fun createPeerConnectionObserver(generation: Long): PeerConnection.Observer =
        object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                val mapped = when (newState) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED,
                    -> WebRtcConnectionState.CONNECTED
                    PeerConnection.IceConnectionState.DISCONNECTED -> WebRtcConnectionState.DISCONNECTED
                    PeerConnection.IceConnectionState.FAILED -> WebRtcConnectionState.FAILED
                    PeerConnection.IceConnectionState.CLOSED -> WebRtcConnectionState.IDLE
                    PeerConnection.IceConnectionState.NEW,
                    PeerConnection.IceConnectionState.CHECKING,
                    null,
                    -> WebRtcConnectionState.CONNECTING
                }
                synchronized(lock) {
                    if (generation != sessionGeneration) return
                }
                _connectionState.value = mapped
                _events.tryEmit(WebRtcSenderEvent.ConnectionStateChanged(mapped))
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                val mapped = when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> WebRtcConnectionState.CONNECTED
                    PeerConnection.PeerConnectionState.DISCONNECTED -> WebRtcConnectionState.DISCONNECTED
                    PeerConnection.PeerConnectionState.FAILED -> WebRtcConnectionState.FAILED
                    PeerConnection.PeerConnectionState.CLOSED -> WebRtcConnectionState.IDLE
                    PeerConnection.PeerConnectionState.NEW,
                    PeerConnection.PeerConnectionState.CONNECTING,
                    null,
                    -> return
                }
                synchronized(lock) {
                    if (generation != sessionGeneration) return
                }
                _connectionState.value = mapped
                _events.tryEmit(WebRtcSenderEvent.ConnectionStateChanged(mapped))
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) = Unit

            override fun onIceCandidate(candidate: IceCandidate?) {
                val ice = candidate ?: return
                synchronized(lock) {
                    if (generation != sessionGeneration) return
                }
                _events.tryEmit(
                    WebRtcSenderEvent.IceCandidateGenerated(
                        sdpMid = ice.sdpMid ?: "0",
                        sdpMLineIndex = ice.sdpMLineIndex,
                        candidate = ice.sdp,
                    ),
                )
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
            override fun onAddStream(stream: MediaStream?) = Unit
            override fun onRemoveStream(stream: MediaStream?) = Unit
            override fun onDataChannel(dataChannel: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) = Unit
        }

    private abstract class SdpObserverAdapter : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    private companion object {
        const val VIDEO_TRACK_ID = "ctrl_screen_video"
        const val MEDIA_STREAM_ID = "ctrl_screen_stream"
        const val STATS_POLL_INTERVAL_MS = 2000L

        private val factoryInitialized = AtomicBoolean(false)

        fun ensureFactoryInitialized(context: Context) {
            if (factoryInitialized.compareAndSet(false, true)) {
                val options = PeerConnectionFactory.InitializationOptions
                    .builder(context.applicationContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
                PeerConnectionFactory.initialize(options)
            }
        }
    }
}
