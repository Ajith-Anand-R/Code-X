package com.codex.admin.feature.webrtc_receiver.domain.telemetry

import com.codex.admin.core.model.QualityTier
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamQualityCalculatorTest {

    private val calculator = StreamQualityCalculator()

    @Test
    fun calculateTier_returnsUnknownWhenNoStatsOrAllZero() {
        assertEquals(
            QualityTier.UNKNOWN,
            StreamQualityCalculator.calculateTier(fps = 24, rttMs = 10, packetLossPercent = 0f, hasStats = false),
        )
        assertEquals(
            QualityTier.UNKNOWN,
            StreamQualityCalculator.calculateTier(fps = 0, rttMs = 0L, packetLossPercent = 0f, hasStats = true),
        )
    }

    @Test
    fun calculateTier_returnsGoodForHealthyLanStream() {
        assertEquals(
            QualityTier.GOOD,
            StreamQualityCalculator.calculateTier(fps = 24, rttMs = 12L, packetLossPercent = 0.2f),
        )
        assertEquals(
            QualityTier.GOOD,
            StreamQualityCalculator.calculateTier(fps = 18, rttMs = 99L, packetLossPercent = 1.49f),
        )
    }

    @Test
    fun calculateTier_returnsFairForModerateRttLossOrFps() {
        assertEquals(
            QualityTier.FAIR,
            StreamQualityCalculator.calculateTier(fps = 24, rttMs = 120L, packetLossPercent = 0.1f),
        )
        assertEquals(
            QualityTier.FAIR,
            StreamQualityCalculator.calculateTier(fps = 24, rttMs = 15L, packetLossPercent = 2.0f),
        )
        assertEquals(
            QualityTier.FAIR,
            StreamQualityCalculator.calculateTier(fps = 15, rttMs = 15L, packetLossPercent = 0.0f),
        )
    }

    @Test
    fun calculateTier_returnsPoorForHighLossHighLatencyOrLowFps() {
        assertEquals(
            QualityTier.POOR,
            StreamQualityCalculator.calculateTier(fps = 24, rttMs = 20L, packetLossPercent = 5.0f),
        )
        assertEquals(
            QualityTier.POOR,
            StreamQualityCalculator.calculateTier(fps = 24, rttMs = 250L, packetLossPercent = 0.1f),
        )
        assertEquals(
            QualityTier.POOR,
            StreamQualityCalculator.calculateTier(fps = 8, rttMs = 10L, packetLossPercent = 0.0f),
        )
    }

    @Test
    fun computeMetrics_calculatesDeltaBitrateFpsLossJitterAndRtt() {
        val previous = InboundVideoStatsSnapshot(
            timestampMs = 10_000L,
            bytesReceived = 1_000_000L,
            framesDecoded = 200L,
            framesPerSecond = null,
            frameWidth = 1080,
            frameHeight = 1920,
            packetsReceived = 1_000L,
            packetsLost = 5L,
            jitterSeconds = 0.004,
        )
        // 2 seconds later: +500,000 bytes (2000 kbps), +48 frames (24 fps), 198 received + 2 lost (~1% loss)
        val current = InboundVideoStatsSnapshot(
            timestampMs = 12_000L,
            bytesReceived = 1_500_000L,
            framesDecoded = 248L,
            framesPerSecond = null,
            frameWidth = 1080,
            frameHeight = 1920,
            packetsReceived = 1_198L,
            packetsLost = 7L,
            jitterSeconds = 0.0065,
        )
        val pair = CandidatePairStatsSnapshot(currentRoundTripTimeSeconds = 0.014)

        val metrics = calculator.computeMetrics(current, previous, pair)

        assertEquals(24, metrics.fps)
        assertEquals(1080, metrics.width)
        assertEquals(1920, metrics.height)
        assertEquals(2000, metrics.bitrateKbps)
        assertEquals(14L, metrics.rttMs)
        assertEquals(1.0f, metrics.packetLossPercent, 0.01f)
        assertEquals(6.5f, metrics.jitterMs, 0.01f)
        assertEquals(QualityTier.GOOD, metrics.tier)
    }
}
