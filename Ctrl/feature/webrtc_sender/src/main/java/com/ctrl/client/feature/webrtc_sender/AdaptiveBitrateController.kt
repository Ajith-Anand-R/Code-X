package com.ctrl.client.feature.webrtc_sender

import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.core.model.StreamConfig
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpSender

/**
 * Configuration bounds for adaptive screen-sharing transmission (1.5–3.5 Mbps, 15–24 fps).
 */
data class AdaptiveBitrateConfig(
    val minBitrateKbps: Int = DEFAULT_MIN_BITRATE_KBPS,
    val maxBitrateKbps: Int = DEFAULT_MAX_BITRATE_KBPS,
    val initialBitrateKbps: Int = DEFAULT_INITIAL_BITRATE_KBPS,
    val minFps: Int = DEFAULT_MIN_FPS,
    val maxFps: Int = DEFAULT_MAX_FPS,
    val initialFps: Int = DEFAULT_INITIAL_FPS,
    val severeLossThresholdPercent: Float = 8.0f,
    val severeRttThresholdMs: Long = 300L,
    val sustainedSevereCountForScaling: Int = 3,
) {
    companion object {
        const val DEFAULT_MIN_BITRATE_KBPS = 1500
        const val DEFAULT_MAX_BITRATE_KBPS = 3500
        const val DEFAULT_INITIAL_BITRATE_KBPS = 2500
        const val DEFAULT_MIN_FPS = 15
        const val DEFAULT_MAX_FPS = 24
        const val DEFAULT_INITIAL_FPS = 24

        fun fromStreamConfig(streamConfig: StreamConfig): AdaptiveBitrateConfig {
            val clampedMaxBitrate = streamConfig.maxBitrateKbps
                .coerceIn(DEFAULT_MIN_BITRATE_KBPS, DEFAULT_MAX_BITRATE_KBPS)
            val clampedMaxFps = streamConfig.targetFps
                .coerceIn(DEFAULT_MIN_FPS, DEFAULT_MAX_FPS)
            return AdaptiveBitrateConfig(
                maxBitrateKbps = clampedMaxBitrate,
                initialBitrateKbps = minOf(DEFAULT_INITIAL_BITRATE_KBPS, clampedMaxBitrate)
                    .coerceAtLeast(DEFAULT_MIN_BITRATE_KBPS),
                maxFps = clampedMaxFps,
                initialFps = clampedMaxFps,
            )
        }
    }
}

/**
 * Target RTP sender parameters produced by [AdaptiveBitrateController].
 */
data class BitrateTarget(
    val maxBitrateKbps: Int,
    val targetFps: Int,
    val degradationPreference: RtpParameters.DegradationPreference,
    val scaleResolutionDownBy: Double = 1.0,
) {
    val maxBitrateBps: Int get() = maxBitrateKbps * 1000
}

/**
 * Network quality sample extracted from WebRTC [RTCStatsReport] or remote [SignalingMessage.QualityFeedback].
 */
data class NetworkQualitySample(
    val rttMs: Long,
    val packetLossPercent: Float,
)

/**
 * Dynamically adjusts [RtpSender] `maxBitrateBps` and `maxFramerate` based on packet loss and RTT
 * while preserving crisp readable text (`DegradationPreference.MAINTAIN_RESOLUTION`).
 *
 * Resolution scaling is avoided completely on mild/moderate congestion (FPS and bitrate absorb
 * congestion first) and is only permitted if severe packet loss or RTT persists for multiple
 * consecutive samples, snapping back immediately once the network recovers.
 */
class AdaptiveBitrateController(
    private var config: AdaptiveBitrateConfig = AdaptiveBitrateConfig(),
) {
    private val lock = Any()
    private var currentBitrateKbps: Int = config.initialBitrateKbps
        .coerceIn(config.minBitrateKbps, config.maxBitrateKbps)
    private var currentFps: Int = config.initialFps
        .coerceIn(config.minFps, config.maxFps)
    private var severeStreak: Int = 0
    private var currentPreference: RtpParameters.DegradationPreference =
        RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
    private var currentScaleDownBy: Double = 1.0

    val currentTarget: BitrateTarget
        get() = synchronized(lock) {
            BitrateTarget(
                maxBitrateKbps = currentBitrateKbps,
                targetFps = currentFps,
                degradationPreference = currentPreference,
                scaleResolutionDownBy = currentScaleDownBy,
            )
        }

    fun reset(newConfig: AdaptiveBitrateConfig = config) {
        synchronized(lock) {
            config = newConfig
            currentBitrateKbps = newConfig.initialBitrateKbps
                .coerceIn(newConfig.minBitrateKbps, newConfig.maxBitrateKbps)
            currentFps = newConfig.initialFps
                .coerceIn(newConfig.minFps, newConfig.maxFps)
            severeStreak = 0
            currentPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            currentScaleDownBy = 1.0
        }
    }

    fun onQualityFeedback(feedback: SignalingMessage.QualityFeedback): BitrateTarget =
        evaluate(rttMs = feedback.rttMs, packetLossPercent = feedback.packetLossPercent)

    fun onRtcStatsReport(report: RTCStatsReport): BitrateTarget? {
        val sample = RtcStatsExtractor.extract(report) ?: return null
        return evaluate(rttMs = sample.rttMs, packetLossPercent = sample.packetLossPercent)
    }

    /**
     * Evaluates a new network sample and computes updated [BitrateTarget].
     */
    fun evaluate(rttMs: Long, packetLossPercent: Float): BitrateTarget = synchronized(lock) {
        val safeRtt = rttMs.coerceAtLeast(0L)
        val safeLoss = packetLossPercent.coerceIn(0f, 100f)

        val isSevere = safeLoss >= config.severeLossThresholdPercent ||
            safeRtt >= config.severeRttThresholdMs
        val isModerate = !isSevere && (safeLoss >= 1.5f || safeRtt >= 80L)

        when {
            isSevere -> {
                severeStreak++
                currentBitrateKbps = config.minBitrateKbps
                currentFps = config.minFps
                if (severeStreak >= config.sustainedSevereCountForScaling) {
                    currentPreference = RtpParameters.DegradationPreference.BALANCED
                    currentScaleDownBy = 1.25
                } else {
                    currentPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
                    currentScaleDownBy = 1.0
                }
            }

            isModerate -> {
                // Absorb moderate congestion via FPS and bitrate so text remains sharp.
                severeStreak = 0
                currentPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
                currentScaleDownBy = 1.0
                currentBitrateKbps = (currentBitrateKbps - MODERATE_BITRATE_STEP_KBPS)
                    .coerceIn(config.minBitrateKbps, config.maxBitrateKbps)
                currentFps = (currentFps - MODERATE_FPS_STEP)
                    .coerceIn(config.minFps, config.maxFps)
            }

            else -> {
                // Healthy network: snap back to MAINTAIN_RESOLUTION and ramp up smoothly.
                severeStreak = 0
                currentPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
                currentScaleDownBy = 1.0
                currentBitrateKbps = (currentBitrateKbps + HEALTHY_BITRATE_STEP_KBPS)
                    .coerceIn(config.minBitrateKbps, config.maxBitrateKbps)
                currentFps = (currentFps + HEALTHY_FPS_STEP)
                    .coerceIn(config.minFps, config.maxFps)
            }
        }

        BitrateTarget(
            maxBitrateKbps = currentBitrateKbps,
            targetFps = currentFps,
            degradationPreference = currentPreference,
            scaleResolutionDownBy = currentScaleDownBy,
        )
    }

    /**
     * Applies [target] to the given WebRTC [RtpSender].
     */
    fun applyToSender(sender: RtpSender, target: BitrateTarget = currentTarget): Boolean {
        val parameters = sender.parameters ?: return false
        parameters.degradationPreference = target.degradationPreference
        for (encoding in parameters.encodings) {
            encoding.maxBitrateBps = target.maxBitrateBps
            encoding.minBitrateBps = MIN_ENCODER_FLOOR_BPS
            encoding.maxFramerate = target.targetFps
            encoding.scaleResolutionDownBy = target.scaleResolutionDownBy
        }
        return sender.setParameters(parameters)
    }

    private companion object {
        const val MODERATE_BITRATE_STEP_KBPS = 400
        const val HEALTHY_BITRATE_STEP_KBPS = 250
        const val MODERATE_FPS_STEP = 3
        const val HEALTHY_FPS_STEP = 2
        const val MIN_ENCODER_FLOOR_BPS = 500_000
    }
}

/**
 * Extracts packet loss percentage and RTT in milliseconds from a WebRTC [RTCStatsReport].
 */
object RtcStatsExtractor {

    fun extract(report: RTCStatsReport): NetworkQualitySample? {
        val statsMap = report.statsMap ?: return null
        if (statsMap.isEmpty()) return null

        var rttMs: Long? = null
        var lossPercent: Float? = null

        for (stats in statsMap.values) {
            val members = stats.members ?: continue
            when (stats.type) {
                "remote-inbound-rtp" -> {
                    val rttSec = (members["roundTripTime"] as? Number)?.toDouble()
                    if (rttSec != null && rttSec >= 0.0) {
                        rttMs = (rttSec * 1000.0).toLong()
                    }
                    val fractionLost = (members["fractionLost"] as? Number)?.toDouble()
                    if (fractionLost != null && fractionLost >= 0.0) {
                        lossPercent = (fractionLost * 100.0).toFloat().coerceIn(0f, 100f)
                    } else {
                        val packetsLost = (members["packetsLost"] as? Number)?.toLong()
                        val packetsReceived = (members["packetsReceived"] as? Number)?.toLong()
                        if (packetsLost != null && packetsReceived != null && (packetsLost + packetsReceived) > 0) {
                            lossPercent = ((packetsLost.toFloat() / (packetsLost + packetsReceived).toFloat()) * 100f)
                                .coerceIn(0f, 100f)
                        }
                    }
                }

                "candidate-pair" -> {
                    val nominated = members["nominated"] as? Boolean ?: false
                    val state = members["state"] as? String
                    if (rttMs == null && (nominated || state == "succeeded")) {
                        val rttSec = (members["currentRoundTripTime"] as? Number)?.toDouble()
                        if (rttSec != null && rttSec >= 0.0) {
                            rttMs = (rttSec * 1000.0).toLong()
                        }
                    }
                }
            }
        }

        if (rttMs == null && lossPercent == null) return null
        return NetworkQualitySample(
            rttMs = rttMs ?: 0L,
            packetLossPercent = lossPercent ?: 0f,
        )
    }
}
