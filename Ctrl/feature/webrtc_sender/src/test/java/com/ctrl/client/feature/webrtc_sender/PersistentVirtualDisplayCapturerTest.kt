package com.ctrl.client.feature.webrtc_sender

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import com.ctrl.client.feature.screen_capture.ScreenDimensions
import com.ctrl.client.feature.screen_capture.VirtualDisplaySurfaceController
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSink

class PersistentVirtualDisplayCapturerTest {

    private class FakeVirtualDisplaySurfaceController(
        var dimensions: ScreenDimensions = ScreenDimensions(1080, 2400, 420),
        var attachResult: Boolean = true,
    ) : VirtualDisplaySurfaceController {
        val attachCalls = mutableListOf<Triple<Surface, Int, Int>>()
        var detachCount = 0

        override fun getScreenDimensions(): ScreenDimensions = dimensions

        override fun attachSurface(surface: Surface, width: Int, height: Int, dpi: Int): Boolean {
            attachCalls.add(Triple(surface, width, height))
            return attachResult
        }

        override fun detachSurface() {
            detachCount++
        }
    }

    @Test
    fun `startCapture attaches Surface and stopCapture detaches without stopping projection`() {
        val controller = FakeVirtualDisplaySurfaceController(attachResult = true)

        val surfaceTexture = mockk<SurfaceTexture>(relaxed = true)
        val helper = mockk<SurfaceTextureHelper>(relaxed = true)
        every { helper.surfaceTexture } returns surfaceTexture
        every { helper.startListening(any<VideoSink>()) } just runs

        val observer = mockk<CapturerObserver>(relaxed = true)
        val appContext = mockk<Context>(relaxed = true)
        val createdSurface = mockk<Surface>(relaxed = true)

        val capturer = PersistentVirtualDisplayCapturer(controller) { createdSurface }
        assertTrue(capturer.isScreencast)

        capturer.initialize(helper, appContext, observer)
        capturer.startCapture(864, 1920, 24)

        verify(exactly = 1) { helper.setTextureSize(864, 1920) }
        assertEquals(listOf(Triple(createdSurface, 864, 1920)), controller.attachCalls)
        verify(exactly = 1) { helper.startListening(any()) }
        verify(exactly = 1) { observer.onCapturerStarted(true) }

        capturer.stopCapture()

        assertEquals(1, controller.detachCount)
        verify(exactly = 1) { helper.stopListening() }
        verify(exactly = 1) { createdSurface.release() }
        verify(exactly = 1) { helper.dispose() }
        verify(exactly = 1) { observer.onCapturerStopped() }
    }

    @Test
    fun `startCapture reports failure and releases Surface when attachSurface returns false`() {
        val controller = FakeVirtualDisplaySurfaceController(
            dimensions = ScreenDimensions(1080, 1920, 420),
            attachResult = false,
        )

        val helper = mockk<SurfaceTextureHelper>(relaxed = true)
        every { helper.surfaceTexture } returns mockk(relaxed = true)
        val observer = mockk<CapturerObserver>(relaxed = true)
        val createdSurface = mockk<Surface>(relaxed = true)

        val capturer = PersistentVirtualDisplayCapturer(controller) { createdSurface }
        capturer.initialize(helper, mockk(relaxed = true), observer)
        capturer.startCapture(1080, 1920, 24)

        verify(exactly = 1) { createdSurface.release() }
        verify(exactly = 1) { observer.onCapturerStarted(false) }
        verify(exactly = 0) { helper.startListening(any()) }
    }

    @Test
    fun `changeCaptureFormat updates texture size and re-attaches surface`() {
        val controller = FakeVirtualDisplaySurfaceController(attachResult = true)
        val helper = mockk<SurfaceTextureHelper>(relaxed = true)
        every { helper.surfaceTexture } returns mockk(relaxed = true)
        val observer = mockk<CapturerObserver>(relaxed = true)
        val createdSurface = mockk<Surface>(relaxed = true)

        val capturer = PersistentVirtualDisplayCapturer(controller) { createdSurface }
        capturer.initialize(helper, mockk(relaxed = true), observer)
        capturer.startCapture(864, 1920, 24)
        capturer.changeCaptureFormat(1920, 864, 24)

        verify(exactly = 1) { helper.setTextureSize(1920, 864) }
        assertEquals(2, controller.attachCalls.size)
        assertEquals(Triple(createdSurface, 1920, 864), controller.attachCalls[1])
    }
}
