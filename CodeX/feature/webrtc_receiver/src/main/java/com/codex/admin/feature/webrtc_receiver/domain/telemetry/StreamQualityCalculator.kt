package com.codex.admin.feature.webrtc_receiver.domain.telemetry

import com.codex.admin.core.model.QualityTier
import com.codex.admin.core.model.StreamQualityMetrics
import kotlin.math.roundToInt

/**
 * Snapshot of raw WebRTC inbound video RTP counters for delta calculation.
 */
data class InboundVideoStatsSnapshot(
    val timestampMs: Long,
    val bytesReceived: Long,
    val framesDecoded: Long,
    val framesPerSecond: Double?,
    val frameWidth: Int,
    val frameHeight: Int,
    val packetsReceived: Long,
    val packetsLost: Long,
    val jitterSeconds: Double,
)

/**
 * Snapshot of active ICE candidate-pair RTT measurement.
 */
data class CandidatePairStatsSnapshot(
    val currentRoundTripTimeSeconds: Double?,
)

/**
 * Computes [StreamQualityMetrics] and [QualityTier] from consecutive WebRTC stats snapshots.
 */
class StreamQualityCalculator {

    fun computeMetrics(
        current: InboundVideoStatsSnapshot,
        previous: InboundVideoStatsSnapshot?,
        candidatePair: CandidatePairStatsSnapshot?,
    ): StreamQualityMetrics {
        val elapsedMs = if (previous != null) {
            (current.timestampMs - previous.timestampMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val elapsedSeconds = elapsedMs / 1000.0

        val bitrateKbps = if (previous != null && elapsedSeconds > 0.0) {
            val deltaBytes = (current.bytesReceived - previous.bytesReceived).coerceAtLeast(0L)
            ((deltaBytes * 8.0) / elapsedSeconds / 1000.0).roundToInt()
        } else {
            0
        }

        val fps = when {
            current.framesPerSecond != null && current.framesPerSecond > 0.0 ->
                current.framesPerSecond.roundToInt()
            previous != null && elapsedSeconds > 0.0 -> {
                val deltaFrames = (current.framesDecoded - previous.framesDecoded).coerceAtLeast(0L)
                (deltaFrames / elapsedSeconds).roundToInt()
            }
            else -> 0
        }

        val packetLossPercent = computePacketLossPercent(current, previous)
        val rttMs = ((candidatePair?.currentRoundTripTimeSeconds ?: 0.0) * 1000.0)
            .roundToInt()
            .toLong()
            .coerceAtLeast(0L)
        val jitterMs = (current.jitterSeconds * 1000.0).toFloat().coerceAtLeast(0f)

        val hasTrafficOrStats = fps > 0 ||
            bitrateKbps > 0 ||
            rttMs > 0L ||
            packetLossPercent > 0f ||
            current.packetsReceived > 0L

        val tier = calculateTier(
            fps = fps,
            rttMs = rttMs,
            packetLossPercent = packetLossPercent,
            hasStats = hasTrafficOrStats,
        )

        return StreamQualityMetrics(
            fps = fps,
            width = current.frameWidth,
            height = current.frameHeight,
            bitrateKbps = bitrateKbps,
            rttMs = rttMs,
            packetLossPercent = packetLossPercent,
            jitterMs = jitterMs,
            tier = tier,
        )
    }

    private fun computePacketLossPercent(
        current: InboundVideoStatsSnapshot,
        previous: InboundVideoStatsSnapshot?,
    ): Float {
        val deltaReceived = if (previous != null) {
            (current.packetsReceived - previous.packetsReceived).coerceAtLeast(0L)
        } else {
            current.packetsReceived.coerceAtLeast(0L)
        }
        val deltaLost = if (previous != null) {
            (current.packetsLost - previous.packetsLost).coerceAtLeast(0L)
        } else {
            current.packetsLost.coerceAtLeast(0L)
        }
        val total = deltaReceived + deltaLost
        if (total <= 0L) return 0f
        return ((deltaLost.toFloat() / total.toFloat()) * 100f).coerceIn(0f, 100f)
    }

    companion object {
        private const val POOR_LOSS_PERCENT = 5.0f
        private const val FAIR_LOSS_PERCENT = 1.5f
        private const val POOR_RTT_MS = 250L
        private const val FAIR_RTT_MS = 100L
        private const val POOR_FPS_THRESHOLD = 10
        private const val FAIR_FPS_THRESHOLD = 18

        /**
         * Determines qualitative connection health from observed FPS, RTT, and packet loss.
         */
        fun calculateTier(
            fps: Int,
            rttMs: Long,
            packetLossPercent: Float,
            hasStats: Boolean = true,
        ): QualityTier {
            if (!hasStats) return QualityTier.UNKNOWN
            if (fps <= 0 && rttMs <= 0L && packetLossPercent <= 0f) return QualityTier.UNKNOWN

            return when {
                packetLossPercent >= POOR_LOSS_PERCENT ||
                    rttMs >= POOR_RTT_MS ||
                    (fps in 1 until POOR_FPS_THRESHOLD) -> QualityTier.POOR

                packetLossPercent >= FAIR_LOSS_PERCENT ||
                    rttMs >= FAIR_RTT_MS ||
                    (fps in POOR_FPS_THRESHOLD until FAIR_FPS_THRESHOLD) -> QualityTier.FAIR

                else -> QualityTier.GOOD
            }
        }
    }
}
