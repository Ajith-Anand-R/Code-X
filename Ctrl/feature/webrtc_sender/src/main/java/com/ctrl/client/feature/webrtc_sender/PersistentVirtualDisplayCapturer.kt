package com.ctrl.client.feature.webrtc_sender

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import com.ctrl.client.feature.screen_capture.VirtualDisplaySurfaceController
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer

/**
 * WebRTC [VideoCapturer] that bridges [VirtualDisplaySurfaceController] to WebRTC's
 * [SurfaceTextureHelper] and [CapturerObserver].
 *
 * - [startCapture] creates a [Surface] from [SurfaceTextureHelper.getSurfaceTexture] and attaches
 *   it to the already-active VirtualDisplay.
 * - [stopCapture] detaches the Surface (`virtualDisplay.setSurface(null)`), stops listening, and
 *   releases ONLY the [Surface] and [SurfaceTextureHelper] — keeping the underlying MediaProjection
 *   and VirtualDisplay alive for zero-prompt admin reconnects.
 */
class PersistentVirtualDisplayCapturer internal constructor(
    private val virtualDisplayManager: VirtualDisplaySurfaceController,
    private val surfaceFactory: (SurfaceTexture) -> Surface,
) : VideoCapturer {

    constructor(virtualDisplayManager: VirtualDisplaySurfaceController) : this(
        virtualDisplayManager = virtualDisplayManager,
        surfaceFactory = { Surface(it) },
    )

    private val lock = Any()
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var capturerObserver: CapturerObserver? = null
    private var captureSurface: Surface? = null
    private var isCapturing: Boolean = false
    private var isHelperDisposed: Boolean = false

    override fun initialize(
        surfaceTextureHelper: SurfaceTextureHelper,
        applicationContext: Context,
        capturerObserver: CapturerObserver,
    ) {
        synchronized(lock) {
            this.surfaceTextureHelper = surfaceTextureHelper
            this.capturerObserver = capturerObserver
            this.isHelperDisposed = false
        }
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) {
        val evenWidth = toEven(width)
        val evenHeight = toEven(height)

        val helper: SurfaceTextureHelper
        val observer: CapturerObserver
        synchronized(lock) {
            if (isCapturing) return
            helper = surfaceTextureHelper ?: return
            observer = capturerObserver ?: return
            if (isHelperDisposed) return
        }

        val dpi = virtualDisplayManager.getScreenDimensions().densityDpi
        helper.setTextureSize(evenWidth, evenHeight)
        val surface = surfaceFactory(helper.surfaceTexture)
        val attached = virtualDisplayManager.attachSurface(surface, evenWidth, evenHeight, dpi)

        if (!attached) {
            runCatching { surface.release() }
            observer.onCapturerStarted(false)
            return
        }

        synchronized(lock) {
            captureSurface = surface
            isCapturing = true
        }
        helper.startListening { frame ->
            observer.onFrameCaptured(frame)
        }
        observer.onCapturerStarted(true)
    }

    override fun stopCapture() {
        val helper: SurfaceTextureHelper?
        val observer: CapturerObserver?
        val surfaceToRelease: Surface?
        val shouldDisposeHelper: Boolean

        synchronized(lock) {
            helper = surfaceTextureHelper
            observer = capturerObserver
            surfaceToRelease = captureSurface
            captureSurface = null
            isCapturing = false
            shouldDisposeHelper = helper != null && !isHelperDisposed
            if (shouldDisposeHelper) {
                isHelperDisposed = true
            }
        }

        // Detach surface WITHOUT releasing VirtualDisplay or MediaProjection.
        virtualDisplayManager.detachSurface()

        if (helper != null) {
            runCatching { helper.stopListening() }
        }
        runCatching { surfaceToRelease?.release() }
        if (shouldDisposeHelper) {
            runCatching { helper?.dispose() }
        }
        observer?.onCapturerStopped()
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) {
        val evenWidth = toEven(width)
        val evenHeight = toEven(height)

        val helper: SurfaceTextureHelper
        val surface: Surface
        synchronized(lock) {
            if (!isCapturing || isHelperDisposed) return
            helper = surfaceTextureHelper ?: return
            surface = captureSurface ?: return
        }

        val dpi = virtualDisplayManager.getScreenDimensions().densityDpi
        helper.setTextureSize(evenWidth, evenHeight)
        virtualDisplayManager.attachSurface(surface, evenWidth, evenHeight, dpi)
    }

    override fun dispose() {
        val stillCapturing = synchronized(lock) { isCapturing || !isHelperDisposed }
        if (stillCapturing) {
            stopCapture()
        }
        synchronized(lock) {
            surfaceTextureHelper = null
            capturerObserver = null
        }
    }

    override fun isScreencast(): Boolean = true

    private fun toEven(value: Int): Int = maxOf(2, value and 1.inv())
}
