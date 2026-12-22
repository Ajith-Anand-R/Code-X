package com.ctrl.client.feature.screen_capture

/**
 * Physical or resized dimensions of the captured display in pixels along with display density.
 */
data class ScreenDimensions(
    val width: Int,
    val height: Int,
    val densityDpi: Int,
)
