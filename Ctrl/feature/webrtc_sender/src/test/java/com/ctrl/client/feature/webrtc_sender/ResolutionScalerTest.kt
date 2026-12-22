package com.ctrl.client.feature.webrtc_sender

import org.junit.Assert.assertEquals
import org.junit.Test

class ResolutionScalerTest {

    @Test
    fun `portrait phone 1080x2400 scales preserving aspect ratio within 1920px max edge`() {
        val size = ResolutionScaler.computeTargetSize(
            sourceWidth = 1080,
            sourceHeight = 2400,
            maxWidth = 1080,
            maxHeight = 1920,
        )
        assertEquals(864, size.width)
        assertEquals(1920, size.height)
    }

    @Test
    fun `landscape phone 2400x1080 preserves landscape orientation within 1920px max edge`() {
        val size = ResolutionScaler.computeTargetSize(
            sourceWidth = 2400,
            sourceHeight = 1080,
            maxWidth = 1080,
            maxHeight = 1920,
        )
        assertEquals(1920, size.width)
        assertEquals(864, size.height)
    }

    @Test
    fun `720p screen is not upscaled`() {
        val size = ResolutionScaler.computeTargetSize(
            sourceWidth = 720,
            sourceHeight = 1600,
            maxWidth = 1080,
            maxHeight = 1920,
        )
        assertEquals(720, size.width)
        assertEquals(1600, size.height)
    }

    @Test
    fun `odd source dimensions are aligned to even encoder sizes`() {
        val size = ResolutionScaler.computeTargetSize(
            sourceWidth = 721,
            sourceHeight = 1281,
            maxWidth = 1080,
            maxHeight = 1920,
        )
        assertEquals(0, size.width % 2)
        assertEquals(0, size.height % 2)
    }
}
