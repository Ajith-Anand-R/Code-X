package com.ctrl.client.feature.screen_capture

import com.ctrl.client.core.model.CaptureSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureStateMachineTest {

    @Test
    fun `initial state is Idle`() {
        val machine = CaptureStateMachine()
        assertEquals(CaptureSessionState.Idle, machine.state.value)
    }

    @Test
    fun `consent request and cancellation returns to Idle`() {
        val machine = CaptureStateMachine()

        assertTrue(machine.onConsentRequested())
        assertEquals(CaptureSessionState.AwaitingConsent, machine.state.value)

        assertTrue(machine.onConsentCancelled())
        assertEquals(CaptureSessionState.Idle, machine.state.value)
    }

    @Test
    fun `projection start parks in ReadyPaused then transitions cleanly across reconnects`() {
        val machine = CaptureStateMachine()

        assertTrue(machine.onConsentRequested())
        assertTrue(machine.onProjectionStarted(screenWidth = 1080, screenHeight = 2400))
        assertEquals(
            CaptureSessionState.ReadyPaused(screenWidth = 1080, screenHeight = 2400),
            machine.state.value,
        )

        // First admin stream
        assertTrue(machine.onStreamStarted(width = 864, height = 1920, fps = 24, bitrateKbps = 2500))
        assertEquals(
            CaptureSessionState.Streaming(width = 864, height = 1920, fps = 24, bitrateKbps = 2500),
            machine.state.value,
        )

        // Metrics & rotation updates while streaming
        assertTrue(machine.onStreamMetricsUpdated(fps = 20, bitrateKbps = 2000))
        assertEquals(
            CaptureSessionState.Streaming(width = 864, height = 1920, fps = 20, bitrateKbps = 2000),
            machine.state.value,
        )
        assertTrue(machine.onStreamDimensionsUpdated(width = 1920, height = 864))
        assertEquals(
            CaptureSessionState.Streaming(width = 1920, height = 864, fps = 20, bitrateKbps = 2000),
            machine.state.value,
        )

        // Admin StopStream / disconnect pauses back to ReadyPaused without losing projection
        assertTrue(machine.onStreamPaused(screenWidth = 2400, screenHeight = 1080))
        assertEquals(
            CaptureSessionState.ReadyPaused(screenWidth = 2400, screenHeight = 1080),
            machine.state.value,
        )

        // Admin reconnects without re-consent
        assertTrue(machine.onStreamStarted(width = 1920, height = 864, fps = 24, bitrateKbps = 3500))
        assertEquals(
            CaptureSessionState.Streaming(width = 1920, height = 864, fps = 24, bitrateKbps = 3500),
            machine.state.value,
        )
    }

    @Test
    fun `content resize updates ReadyPaused dimensions`() {
        val machine = CaptureStateMachine()
        machine.onProjectionStarted(1080, 2400)

        assertTrue(machine.onContentResized(2400, 1080))
        assertEquals(CaptureSessionState.ReadyPaused(2400, 1080), machine.state.value)
    }

    @Test
    fun `projection stop transitions to Stopped and allows restarting consent later`() {
        val machine = CaptureStateMachine()
        machine.onProjectionStarted(1080, 1920)
        machine.onStreamStarted(1080, 1920, 24, 3000)

        assertTrue(machine.onProjectionStopped())
        assertEquals(CaptureSessionState.Stopped, machine.state.value)
        assertFalse(machine.onProjectionStopped())

        // Cannot stream while Stopped
        assertFalse(machine.onStreamStarted(1080, 1920, 24, 3000))

        // Can start a fresh consent flow after Stopped
        assertTrue(machine.onConsentRequested())
        assertEquals(CaptureSessionState.AwaitingConsent, machine.state.value)
    }

    @Test
    fun `invalid transitions and non-positive dimensions are rejected`() {
        val machine = CaptureStateMachine()

        assertFalse(machine.onStreamStarted(1080, 1920, 24, 3000))
        assertFalse(machine.onStreamPaused(1080, 1920))
        assertFalse(machine.onConsentCancelled())
        assertFalse(machine.onProjectionStarted(0, 1920))
        assertFalse(machine.onProjectionStarted(1080, -1))
        assertEquals(CaptureSessionState.Idle, machine.state.value)
    }
}
