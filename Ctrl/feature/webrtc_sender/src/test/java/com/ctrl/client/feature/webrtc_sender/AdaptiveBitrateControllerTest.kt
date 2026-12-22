package com.ctrl.client.feature.webrtc_sender

import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.core.model.StreamConfig
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.webrtc.RTCStats
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpSender

class AdaptiveBitrateControllerTest {

    @Test
    fun `initial target keeps MAINTAIN_RESOLUTION and bounds within 1500-3500 kbps and 15-24 fps`() {
        val controller = AdaptiveBitrateController(
            AdaptiveBitrateConfig.fromStreamConfig(
                StreamConfig(maxWidth = 1080, maxHeight = 1920, targetFps = 24, maxBitrateKbps = 3500),
            ),
        )
        val initial = controller.currentTarget
        assertEquals(RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION, initial.degradationPreference)
        assertEquals(1.0, initial.scaleResolutionDownBy, 0.0)
        assertTrue(initial.maxBitrateKbps in 1500..3500)
        assertEquals(24, initial.targetFps)
    }

    @Test
    fun `moderate packet loss or RTT lowers bitrate and fps while preserving MAINTAIN_RESOLUTION`() {
        val controller = AdaptiveBitrateController(
            AdaptiveBitrateConfig(initialBitrateKbps = 2500, initialFps = 24),
        )

        val afterModerate = controller.onQualityFeedback(
            SignalingMessage.QualityFeedback(rttMs = 120L, packetLossPercent = 3.0f),
        )

        assertEquals(2100, afterModerate.maxBitrateKbps)
        assertEquals(21, afterModerate.targetFps)
        assertEquals(RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION, afterModerate.degradationPreference)
        assertEquals(1.0, afterModerate.scaleResolutionDownBy, 0.0)
    }

    @Test
    fun `transient severe loss drops to min bitrate and fps without blurring text`() {
        val controller = AdaptiveBitrateController(
            AdaptiveBitrateConfig(initialBitrateKbps = 3000, initialFps = 24),
        )

        val firstSevere = controller.evaluate(rttMs = 350L, packetLossPercent = 10.0f)
        val secondSevere = controller.evaluate(rttMs = 360L, packetLossPercent = 12.0f)

        assertEquals(1500, firstSevere.maxBitrateKbps)
        assertEquals(15, firstSevere.targetFps)
        assertEquals(RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION, firstSevere.degradationPreference)
        assertEquals(1.0, firstSevere.scaleResolutionDownBy, 0.0)

        assertEquals(RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION, secondSevere.degradationPreference)
        assertEquals(1.0, secondSevere.scaleResolutionDownBy, 0.0)
    }

    @Test
    fun `sustained severe loss allows BALANCED scaling then healthy recovery snaps back to MAINTAIN_RESOLUTION`() {
        val controller = AdaptiveBitrateController(
            AdaptiveBitrateConfig(
                initialBitrateKbps = 3000,
                initialFps = 24,
                sustainedSevereCountForScaling = 3,
            ),
        )

        controller.evaluate(rttMs = 350L, packetLossPercent = 9.0f)
        controller.evaluate(rttMs = 380L, packetLossPercent = 11.0f)
        val thirdSevere = controller.evaluate(rttMs = 400L, packetLossPercent = 15.0f)

        assertEquals(1500, thirdSevere.maxBitrateKbps)
        assertEquals(15, thirdSevere.targetFps)
        assertEquals(RtpParameters.DegradationPreference.BALANCED, thirdSevere.degradationPreference)
        assertTrue(thirdSevere.scaleResolutionDownBy > 1.0)

        // Network recovers -> immediately snaps back to MAINTAIN_RESOLUTION and ramps up
        val recovered = controller.evaluate(rttMs = 20L, packetLossPercent = 0.0f)
        assertEquals(RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION, recovered.degradationPreference)
        assertEquals(1.0, recovered.scaleResolutionDownBy, 0.0)
        assertEquals(1750, recovered.maxBitrateKbps)
        assertEquals(17, recovered.targetFps)
    }

    @Test
    fun `healthy samples ramp up to configured ceiling without exceeding max`() {
        val controller = AdaptiveBitrateController(
            AdaptiveBitrateConfig(
                minBitrateKbps = 1500,
                maxBitrateKbps = 3500,
                initialBitrateKbps = 3300,
                minFps = 15,
                maxFps = 24,
                initialFps = 23,
            ),
        )

        val next = controller.evaluate(rttMs = 15L, packetLossPercent = 0.1f)
        assertEquals(3500, next.maxBitrateKbps)
        assertEquals(24, next.targetFps)
    }

    @Test
    fun `RtcStatsExtractor extracts RTT and packet loss from remote-inbound-rtp`() {
        val remoteInbound = RTCStats(
            1000L,
            "remote-inbound-rtp",
            "RTCInbound",
            mapOf(
                "roundTripTime" to 0.045,
                "fractionLost" to 0.025,
            ),
        )
        val report = RTCStatsReport(1000L, mapOf("RTCInbound" to remoteInbound))

        val sample = RtcStatsExtractor.extract(report)
        assertNotNull(sample)
        assertEquals(45L, sample!!.rttMs)
        assertEquals(2.5f, sample.packetLossPercent, 0.01f)
    }

    @Test
    fun `RtcStatsExtractor returns null when report has no RTT or loss stats`() {
        val report = RTCStatsReport(1000L, emptyMap())
        assertNull(RtcStatsExtractor.extract(report))
    }

    @Test
    fun `applyToSender configures RtpParameters with MAINTAIN_RESOLUTION and target caps`() {
        val encoding = RtpParameters.Encoding(null, true, 1.0)
        val ctor = RtpParameters::class.java.declaredConstructors.first()
        ctor.isAccessible = true
        val params = ctor.newInstance(
            "tx-1",
            RtpParameters.DegradationPreference.DISABLED,
            null,
            null,
            emptyList<RtpParameters.HeaderExtension>(),
            mutableListOf(encoding),
            emptyList<RtpParameters.Codec>(),
        ) as RtpParameters

        val sender = mockk<RtpSender>()
        every { sender.parameters } returns params
        every { sender.setParameters(params) } returns true

        val controller = AdaptiveBitrateController()
        val target = BitrateTarget(
            maxBitrateKbps = 2800,
            targetFps = 20,
            degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION,
            scaleResolutionDownBy = 1.0,
        )

        assertTrue(controller.applyToSender(sender, target))
        assertEquals(RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION, params.degradationPreference)
        assertEquals(2_800_000, encoding.maxBitrateBps)
        assertEquals(20, encoding.maxFramerate)
        assertEquals(1.0, encoding.scaleResolutionDownBy ?: 0.0, 0.0)
        verify(exactly = 1) { sender.setParameters(params) }
    }
}
