package com.ctrl.client.feature.webrtc_sender

import kotlin.math.roundToInt

/**
 * Target capture/encode dimensions in pixels.
 */
data class CaptureSize(
    val width: Int,
    val height: Int,
)

/**
 * Computes aspect-ratio-preserving capture dimensions capped at up to 1080p (1920px max edge),
 * ensuring even dimensions required by hardware H.264/VP8 encoders without upscaling smaller screens.
 */
object ResolutionScaler {

    const val DEFAULT_MAX_SHORT_EDGE = 1080
    const val DEFAULT_MAX_LONG_EDGE = 1920

    /**
     * Scales [sourceWidth] x [sourceHeight] to fit within [maxWidth] and [maxHeight] while
     * preserving orientation and aspect ratio. Never upscales past the source resolution.
     */
    fun computeTargetSize(
        sourceWidth: Int,
        sourceHeight: Int,
        maxWidth: Int = DEFAULT_MAX_SHORT_EDGE,
        maxHeight: Int = DEFAULT_MAX_LONG_EDGE,
    ): CaptureSize {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive: ${sourceWidth}x$sourceHeight"
        }

        val effectiveMaxLong = maxOf(maxWidth, maxHeight).coerceAtLeast(2)
        val effectiveMaxShort = minOf(maxWidth, maxHeight).coerceAtLeast(2)

        val isPortrait = sourceHeight >= sourceWidth
        val boundW = if (isPortrait) effectiveMaxShort else effectiveMaxLong
        val boundH = if (isPortrait) effectiveMaxLong else effectiveMaxShort

        val scale = minOf(
            1.0,
            boundW.toDouble() / sourceWidth.toDouble(),
            boundH.toDouble() / sourceHeight.toDouble(),
        )

        val rawWidth = (sourceWidth * scale).roundToInt()
        val rawHeight = (sourceHeight * scale).roundToInt()

        return CaptureSize(
            width = toEven(rawWidth),
            height = toEven(rawHeight),
        )
    }

    private fun toEven(value: Int): Int = maxOf(2, value and 1.inv())
}
