package com.ctrl.client.feature.session_management

import android.app.Activity
import android.content.Intent
import com.ctrl.client.core.model.CaptureSessionState
import com.ctrl.client.core.model.ClientConnectionState
import com.ctrl.client.core.model.PairedAdminInfo
import com.ctrl.client.core.model.QrPairingPayload
import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.core.model.StreamConfig
import com.ctrl.client.feature.device_registration.domain.RegistrationRepository
import com.ctrl.client.feature.device_registration.domain.StoredPairingCredentials
import com.ctrl.client.feature.local_connection.CtrlSignalingClient
import com.ctrl.client.feature.webrtc_sender.WebRtcConnectionState
import com.ctrl.client.feature.webrtc_sender.WebRtcSenderEvent
import io.mockk.mockk
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionCoordinatorTest {

    private val sampleAdmin = PairedAdminInfo(
        deviceId = "dev-1",
        adminId = "admin-1",
        adminName = "Desk Admin",
        host = "192.168.1.10",
        port = 8443,
        serviceName = "CodeX",
        certFingerprint = "a".repeat(64),
        pairedAtEpochMs = 1000L
    )

    private class FakeRegistrationRepository(
        initialAdmin: PairedAdminInfo? = null
    ) : RegistrationRepository {
        val pairedFlow = MutableStateFlow(initialAdmin)
        override val pairedAdminFlow: Flow<PairedAdminInfo?> = pairedFlow
        var clearPairingCalls = 0
        var lastUpdatedEndpoint: Pair<String, Int>? = null

        override suspend fun getOrCreateDeviceId(): String = "dev-1"
        override fun getDeviceName(): String = "Pixel 9"
        override fun getDeviceModel(): String = "Google Pixel 9"

        override suspend fun savePairedAdmin(
            payload: QrPairingPayload,
            adminId: String,
            adminName: String,
            deviceSecret: String
        ): PairedAdminInfo = error("Not used in coordinator tests")

        override suspend fun getStoredCredentials(): StoredPairingCredentials? =
            pairedFlow.value?.let { StoredPairingCredentials(it, "secret-1") }

        override suspend fun updateEndpoint(host: String, port: Int) {
            lastUpdatedEndpoint = host to port
        }

        override suspend fun clearPairing() {
            clearPairingCalls += 1
            pairedFlow.value = null
        }
    }

    private class FakeSignalingClient : CtrlSignalingClient {
        val connectionFlow = MutableStateFlow<ClientConnectionState>(ClientConnectionState.Disconnected)
        val incomingFlow = MutableSharedFlow<SignalingMessage>(extraBufferCapacity = 32)
        val endpointFlow = MutableStateFlow<Pair<String, Int>?>(null)

        override val connectionState: StateFlow<ClientConnectionState> = connectionFlow.asStateFlow()
        override val incomingMessages: SharedFlow<SignalingMessage> = incomingFlow.asSharedFlow()
        override val activeEndpoint: StateFlow<Pair<String, Int>?> = endpointFlow.asStateFlow()

        val sentMessages = mutableListOf<SignalingMessage>()
        var connectCalls = 0
        var disconnectCalls = 0
        var lastClearSession: Boolean? = null

        override suspend fun pairWithAdmin(
            payload: QrPairingPayload,
            deviceId: String,
            deviceName: String,
            model: String
        ): Result<SignalingMessage.PairAccepted> = error("Not used in coordinator tests")

        override fun connect(
            host: String,
            port: Int,
            certFingerprint: String,
            deviceId: String,
            deviceName: String,
            deviceSecret: String,
            adminId: String
        ) {
            connectCalls += 1
        }

        override fun disconnect(clearSession: Boolean) {
            disconnectCalls += 1
            lastClearSession = clearSession
            connectionFlow.value = ClientConnectionState.Disconnected
        }

        override fun send(message: SignalingMessage): Boolean {
            sentMessages += message
            return true
        }
    }

    private class FakeCaptureSessionController : CaptureSessionController {
        val captureFlow = MutableStateFlow<CaptureSessionState>(CaptureSessionState.Idle)
        override val captureState: StateFlow<CaptureSessionState> = captureFlow.asStateFlow()
        override var isProjectionActive: Boolean = false
        var stopProjectionCalls = 0

        override fun markAwaitingConsent(): Boolean {
            captureFlow.value = CaptureSessionState.AwaitingConsent
            return true
        }

        override fun markConsentCancelled(): Boolean {
            captureFlow.value = CaptureSessionState.Idle
            return true
        }

        override fun stopProjection() {
            stopProjectionCalls += 1
            isProjectionActive = false
            captureFlow.value = CaptureSessionState.Stopped
        }
    }

    private class FakeStreamSenderController : StreamSenderController {
        val rtcStateFlow = MutableStateFlow(WebRtcConnectionState.IDLE)
        val rtcEventsFlow = MutableSharedFlow<WebRtcSenderEvent>(extraBufferCapacity = 32)
        override val connectionState: StateFlow<WebRtcConnectionState> = rtcStateFlow.asStateFlow()
        override val events: SharedFlow<WebRtcSenderEvent> = rtcEventsFlow.asSharedFlow()
        override var isStreaming: Boolean = false

        val startedConfigs = mutableListOf<StreamConfig>()
        var stopStreamCalls = 0

        override fun startStream(config: StreamConfig) {
            startedConfigs += config
            isStreaming = true
        }

        override fun onRemoteSdpAnswer(sdp: String) = Unit
        override fun onRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) = Unit
        override fun onQualityFeedback(feedback: SignalingMessage.QualityFeedback) = Unit

        override fun stopStream() {
            stopStreamCalls += 1
            isStreaming = false
        }
    }

    private class FakeProjectionServiceController : MediaProjectionServiceController {
        var startCalls = 0
        var stopCalls = 0
        var lastResultCode: Int? = null

        override fun startProjection(resultCode: Int, resultData: Intent) {
            startCalls += 1
            lastResultCode = resultCode
        }

        override fun stopProjection() {
            stopCalls += 1
        }
    }

    private data class Harness(
        val registrationRepo: FakeRegistrationRepository,
        val signaling: FakeSignalingClient,
        val capture: FakeCaptureSessionController,
        val sender: FakeStreamSenderController,
        val service: FakeProjectionServiceController,
        val coordinator: SessionCoordinator,
        val scope: CoroutineScope,
    )

    private fun createHarness(
        testScheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
        initialAdmin: PairedAdminInfo? = null
    ): Harness {
        var uncaught: Throwable? = null
        val handler = CoroutineExceptionHandler { _, throwable ->
            uncaught = throwable
        }
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler) + handler)
        val repo = FakeRegistrationRepository(initialAdmin)
        val signaling = FakeSignalingClient()
        val capture = FakeCaptureSessionController()
        val sender = FakeStreamSenderController()
        val service = FakeProjectionServiceController()
        val coordinator = SessionCoordinator(
            registrationRepository = repo,
            signalingClient = signaling,
            virtualDisplayManager = capture,
            webRtcSenderClient = sender,
            projectionServiceController = service,
            scope = scope
        )
        uncaught?.let { throw AssertionError("Uncaught coroutine exception in init", it) }
        return Harness(repo, signaling, capture, sender, service, coordinator, scope)
    }

    @Test
    fun `consent result starts foreground service and ReadyPaused sends SessionReady without encoding`() = runTest {
        val h = createHarness(testScheduler, sampleAdmin)
        try {
            h.signaling.connectionFlow.value = ClientConnectionState.Connected

            val intent = mockk<Intent>(relaxed = true)
            h.coordinator.onMediaProjectionConsentResult(Activity.RESULT_OK, intent)
            assertEquals(1, h.service.startCalls)
            assertEquals(Activity.RESULT_OK, h.service.lastResultCode)

            h.capture.isProjectionActive = true
            h.capture.captureFlow.value = CaptureSessionState.ReadyPaused(1080, 1920)

            assertTrue(
                h.signaling.sentMessages.contains(SignalingMessage.SessionReady(1080, 1920))
            )
            assertTrue(h.sender.startedConfigs.isEmpty())
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun `StartStream spins up WebRTC and StopStream disposes WebRTC while keeping projection alive`() = runTest {
        val h = createHarness(testScheduler, sampleAdmin)
        try {
            h.signaling.connectionFlow.value = ClientConnectionState.Connected
            h.capture.isProjectionActive = true
            h.capture.captureFlow.value = CaptureSessionState.ReadyPaused(1080, 1920)

            h.signaling.incomingFlow.emit(SignalingMessage.StartStream(1080, 1920, 24, 3500))
            assertEquals(listOf(StreamConfig(1080, 1920, 24, 3500)), h.sender.startedConfigs)

            h.capture.captureFlow.value = CaptureSessionState.Streaming(1080, 1920, 24, 3500)
            assertTrue(h.coordinator.state.value.isAdminViewing)

            // StopStream disposes WebRTC only; MediaProjection stays active!
            h.signaling.incomingFlow.emit(SignalingMessage.StopStream("Admin closed viewer"))
            assertEquals(1, h.sender.stopStreamCalls)
            assertEquals(0, h.service.stopCalls)
            assertEquals(0, h.capture.stopProjectionCalls)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun `WebSocket disconnect disposes active WebRTC stream without stopping MediaProjection`() = runTest {
        val h = createHarness(testScheduler, sampleAdmin)
        try {
            h.signaling.connectionFlow.value = ClientConnectionState.Connected
            h.capture.isProjectionActive = true
            h.sender.isStreaming = true
            h.capture.captureFlow.value = CaptureSessionState.Streaming(1080, 1920, 24, 3500)

            h.signaling.connectionFlow.value = ClientConnectionState.Error("Socket closed")

            assertEquals(1, h.sender.stopStreamCalls)
            assertEquals(0, h.service.stopCalls)
            assertEquals(0, h.capture.stopProjectionCalls)
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun `user stopScreenSharing stops WebRTC, VirtualDisplay, ForegroundService, and sends SessionStopped`() = runTest {
        val h = createHarness(testScheduler, sampleAdmin)
        try {
            h.signaling.connectionFlow.value = ClientConnectionState.Connected
            h.capture.isProjectionActive = true
            h.sender.isStreaming = true
            h.capture.captureFlow.value = CaptureSessionState.Streaming(1080, 1920, 24, 3500)

            h.coordinator.stopScreenSharing()

            assertEquals(1, h.sender.stopStreamCalls)
            assertEquals(1, h.capture.stopProjectionCalls)
            assertEquals(1, h.service.stopCalls)
            assertTrue(
                h.signaling.sentMessages.contains(SignalingMessage.SessionStopped("User stopped sharing"))
            )
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun `WebRTC events forward SdpOffer and IceCandidate to signaling client`() = runTest {
        val h = createHarness(testScheduler, sampleAdmin)
        try {
            h.sender.rtcEventsFlow.emit(WebRtcSenderEvent.SdpOfferCreated("v=0\r\no=- 1 1 IN IP4 127.0.0.1"))
            h.sender.rtcEventsFlow.emit(WebRtcSenderEvent.IceCandidateGenerated("0", 0, "candidate:1"))

            assertTrue(
                h.signaling.sentMessages.contains(SignalingMessage.SdpOffer("v=0\r\no=- 1 1 IN IP4 127.0.0.1"))
            )
            assertTrue(
                h.signaling.sentMessages.contains(SignalingMessage.IceCandidateMsg("0", 0, "candidate:1"))
            )
        } finally {
            h.scope.cancel()
        }
    }

    @Test
    fun `unpair stops sharing, disconnects signaling, and clears pairing`() = runTest {
        val h = createHarness(testScheduler, sampleAdmin)
        try {
            h.signaling.connectionFlow.value = ClientConnectionState.Connected
            h.capture.isProjectionActive = true

            h.coordinator.unpair()

            assertTrue(h.capture.stopProjectionCalls >= 1)
            assertTrue(h.service.stopCalls >= 1)
            assertTrue(h.signaling.disconnectCalls >= 1)
            assertEquals(true, h.signaling.lastClearSession)
            assertEquals(1, h.registrationRepo.clearPairingCalls)
            assertFalse(h.coordinator.state.value.isAdminViewing)
        } finally {
            h.scope.cancel()
        }
    }
}
