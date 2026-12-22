package com.ctrl.client.feature.screen_capture

import android.view.Surface

/**
 * Abstraction for attaching and detaching an encoding [Surface] on a persistent
 * VirtualDisplay without releasing the underlying MediaProjection session.
 */
interface VirtualDisplaySurfaceController {
    fun getScreenDimensions(): ScreenDimensions
    fun attachSurface(surface: Surface, width: Int, height: Int, dpi: Int): Boolean
    fun detachSurface()
}
