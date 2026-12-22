package com.codex.admin.feature.webrtc_receiver.ui

import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.QualityTier
import com.codex.admin.core.model.SignalingMessage
import com.codex.admin.core.model.StreamQualityMetrics
import com.codex.admin.feature.local_server.LocalServerController
import com.codex.admin.feature.local_server.domain.model.DeviceSignalingEvent
import com.codex.admin.feature.webrtc_receiver.data.ReceiverSignalingOutput
import com.codex.admin.feature.webrtc_receiver.data.WebRtcReceiverClient
import com.codex.admin.feature.webrtc_receiver.domain.model.ViewerConnectionState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenViewerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var pairedDevicesFlow: MutableStateFlow<List<PairedDevice>>
    private lateinit var incomingEventsFlow: MutableSharedFlow<DeviceSignalingEvent>
    private lateinit var clientStateFlow: MutableStateFlow<ViewerConnectionState>
    private lateinit var metricsFlow: MutableStateFlow<StreamQualityMetrics>
    private lateinit var firstFrameFlow: MutableStateFlow<Boolean>
    private lateinit var signalingOutputFlow: MutableSharedFlow<ReceiverSignalingOutput>

    private lateinit var serverController: LocalServerController
    private lateinit var webRtcClient: WebRtcReceiverClient
    private lateinit var viewModel: ScreenViewerViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        pairedDevicesFlow = MutableStateFlow(
            listOf(
                PairedDevice(
                    deviceId = "dev-1",
                    deviceName = "Pixel 9",
                    model = "Pixel 9",
                    isOnline = true,
                    isSessionReady = true,
                ),
            ),
        )
        incomingEventsFlow = MutableSharedFlow(extraBufferCapacity = 16)
        clientStateFlow = MutableStateFlow(ViewerConnectionState.WaitingForDevice)
        metricsFlow = MutableStateFlow(StreamQualityMetrics())
        firstFrameFlow = MutableStateFlow(false)
        signalingOutputFlow = MutableSharedFlow(extraBufferCapacity = 16)

        serverController = mockk(relaxed = true) {
            every { pairedDevices } returns pairedDevicesFlow
            every { incomingEvents } returns incomingEventsFlow
            every { sendStartStream(any(), any()) } returns true
        }
        webRtcClient = mockk(relaxed = true) {
            every { connectionState } returns clientStateFlow
            every { metrics } returns metricsFlow
            every { hasFirstFrame } returns firstFrameFlow
            every { signalingOutput } returns signalingOutputFlow
        }

        viewModel = ScreenViewerViewModel(
            localServerController = serverController,
            webRtcReceiverClient = webRtcClient,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun startViewing_sendsStartStreamAndForwardsSdpOfferAndIce() = runTest {
        viewModel.startViewing("dev-1")
        advanceUntilIdle()

        verify(exactly = 1) { serverController.registerViewingSession("dev-1", "Pixel 9") }
        verify(exactly = 1) { serverController.sendStartStream("dev-1", any()) }

        incomingEventsFlow.emit(DeviceSignalingEvent("dev-1", SignalingMessage.SdpOffer("v=0...")))
        incomingEventsFlow.emit(
            DeviceSignalingEvent(
                "dev-1",
                SignalingMessage.IceCandidateMsg("0", 0, "candidate:1"),
            ),
        )
        advanceUntilIdle()

        verify(exactly = 1) { webRtcClient.handleRemoteOffer("v=0...") }
        verify(exactly = 1) { webRtcClient.addRemoteIceCandidate("0", 0, "candidate:1") }

        signalingOutputFlow.emit(ReceiverSignalingOutput.LocalSdpAnswer("v=0answer"))
        signalingOutputFlow.emit(ReceiverSignalingOutput.QualityFeedbackSample(12L, 0.5f))
        advanceUntilIdle()

        verify(exactly = 1) { serverController.sendSdpAnswer("dev-1", "v=0answer") }
        verify(exactly = 1) { serverController.sendQualityFeedback("dev-1", 12L, 0.5f) }
    }

    @Test
    fun disconnect_sendsStopStreamOnceAndClosesPeerConnection() = runTest {
        viewModel.startViewing("dev-1")
        advanceUntilIdle()

        metricsFlow.value = StreamQualityMetrics(fps = 24, rttMs = 10L, tier = QualityTier.GOOD)
        advanceUntilIdle()
        assertEquals(QualityTier.GOOD, viewModel.uiState.value.metrics.tier)

        viewModel.toggleFullscreen()
        viewModel.toggleStatsExpanded()
        assertTrue(viewModel.uiState.value.isFullscreen)
        assertTrue(viewModel.uiState.value.isStatsExpanded)

        viewModel.disconnect()
        viewModel.disconnect()
        advanceUntilIdle()

        verify(exactly = 1) { serverController.sendStopStream("dev-1", any()) }
        verify(atLeast = 1) { webRtcClient.closeConnection() }
        assertTrue(viewModel.uiState.value.connectionState is ViewerConnectionState.Stopped)
        assertFalse(viewModel.uiState.value.hasFirstFrame)
    }

    @Test
    fun startViewing_whenDeviceOffline_setsErrorState() = runTest {
        every { serverController.sendStartStream("dev-offline", any()) } returns false

        viewModel.startViewing("dev-offline")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.connectionState is ViewerConnectionState.Error)
        verify(exactly = 1) { serverController.unregisterViewingSession("dev-offline") }
    }
}
