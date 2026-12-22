package com.ctrl.client.feature.screen_capture

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Handler
import android.view.Surface
import com.ctrl.client.core.model.CaptureSessionState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the single long-lived [MediaProjection] and parked [VirtualDisplay] for the Ctrl client.
 *
 * When the admin is not viewing, the VirtualDisplay remains alive with `surface = null` (zero frame
 * delivery and zero CPU/GPU encoding overhead). When an admin connects and sends `StartStream`,
 * [attachSurface] attaches WebRTC's encoding Surface to the existing VirtualDisplay without showing
 * another OS screen-capture consent dialog. When the admin stops viewing or disconnects,
 * [detachSurface] sets `surface = null` without releasing the VirtualDisplay or MediaProjection.
 */
@Singleton
open class PersistentVirtualDisplayManager @Inject constructor(
    @ApplicationContext private val context: Context,
) : VirtualDisplaySurfaceController {
    private val lock = Any()
    private val stateMachine = CaptureStateMachine()

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var attachedSurface: Surface? = null
    private var stopServiceCallback: (() -> Unit)? = null
    private var isReleasing: Boolean = false

    private var currentDisplayWidth: Int = 0
    private var currentDisplayHeight: Int = 0
    private var currentDisplayDpi: Int = 0

    private val _screenDimensions = MutableStateFlow(
        ScreenMetricsProvider.getCurrentDimensions(context),
    )

    /**
     * Current lifecycle state of the persistent capture session.
     */
    open val captureState: StateFlow<CaptureSessionState>
        get() = stateMachine.state

    /**
     * Latest captured display dimensions (updated on initial start and `onCapturedContentResize`).
     */
    open val screenDimensions: StateFlow<ScreenDimensions>
        get() = _screenDimensions.asStateFlow()

    /**
     * Returns `true` while a live [MediaProjection] and [VirtualDisplay] are held.
     */
    open val isProjectionActive: Boolean
        get() = synchronized(lock) {
            mediaProjection != null && virtualDisplay != null && !isReleasing
        }

    override fun getScreenDimensions(): ScreenDimensions = _screenDimensions.value

    open fun markAwaitingConsent(): Boolean = stateMachine.onConsentRequested()

    open fun markConsentCancelled(): Boolean = stateMachine.onConsentCancelled()

    /**
     * Attaches a WebRTC encoding [surface] to the existing [VirtualDisplay], resizing it if needed
     * to match the requested capture dimensions.
     *
     * @return `true` if the surface was attached to an active projection, `false` otherwise.
     */
    override fun attachSurface(surface: Surface, width: Int, height: Int, dpi: Int): Boolean {
        if (width <= 0 || height <= 0 || dpi <= 0 || !surface.isValid) {
            return false
        }
        synchronized(lock) {
            val display = virtualDisplay ?: return false
            if (mediaProjection == null || isReleasing) return false

            if (width != currentDisplayWidth || height != currentDisplayHeight || dpi != currentDisplayDpi) {
                display.resize(width, height, dpi)
                currentDisplayWidth = width
                currentDisplayHeight = height
                currentDisplayDpi = dpi
            }
            attachedSurface = surface
            display.setSurface(surface)
            return true
        }
    }

    /**
     * Parks the [VirtualDisplay] by setting `surface = null` WITHOUT releasing the VirtualDisplay
     * or MediaProjection, dropping frame delivery to zero while allowing instant reconnects.
     */
    override fun detachSurface() {
        val dims = synchronized(lock) {
            attachedSurface = null
            virtualDisplay?.setSurface(null)
            _screenDimensions.value
        }
        stateMachine.onStreamPaused(dims.width, dims.height)
    }

    open fun notifyStreamingStarted(width: Int, height: Int, fps: Int, bitrateKbps: Int) {
        stateMachine.onStreamStarted(width, height, fps, bitrateKbps)
    }

    open fun updateStreamingMetrics(fps: Int, bitrateKbps: Int) {
        stateMachine.onStreamMetricsUpdated(fps, bitrateKbps)
    }

    open fun updateStreamingDimensions(width: Int, height: Int) {
        stateMachine.onStreamDimensionsUpdated(width, height)
    }

    /**
     * Stops the entire MediaProjection session (equivalent to tapping "Stop Sharing") and stops
     * the foreground service if running.
     */
    open fun stopProjection() {
        val stopCallback = releaseProjectionInternal(fromSystemStop = false)
        stopCallback?.invoke()
    }

    /**
     * Called by [MediaProjectionForegroundService] after acquiring the single-use [MediaProjection].
     * Registers [MediaProjection.Callback] BEFORE creating the single parked [VirtualDisplay]
     * (required on Android 14+).
     */
    internal fun initializeProjection(
        projection: MediaProjection,
        dimensions: ScreenDimensions,
        mainHandler: Handler,
        onServiceStopRequested: () -> Unit,
    ): Boolean {
        // Release any stale session before initializing the new projection.
        releaseProjectionInternal(fromSystemStop = false)

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                val stopCallback = releaseProjectionInternal(fromSystemStop = true)
                stopCallback?.invoke()
            }

            override fun onCapturedContentResize(width: Int, height: Int) {
                if (width <= 0 || height <= 0) return
                handleCapturedContentResize(width, height)
            }
        }

        synchronized(lock) {
            isReleasing = false
            mediaProjection = projection
            projectionCallback = callback
            stopServiceCallback = onServiceStopRequested
            _screenDimensions.value = dimensions
            currentDisplayWidth = dimensions.width
            currentDisplayHeight = dimensions.height
            currentDisplayDpi = dimensions.densityDpi

            // Must register callback before createVirtualDisplay on API 34+.
            projection.registerCallback(callback, mainHandler)

            val display = projection.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                dimensions.width,
                dimensions.height,
                dimensions.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                null, // Parked initially with surface = null (zero frame delivery).
                null,
                mainHandler,
            )
            if (display == null) {
                runCatching { projection.unregisterCallback(callback) }
                runCatching { projection.stop() }
                mediaProjection = null
                projectionCallback = null
                stopServiceCallback = null
                stateMachine.onProjectionStopped()
                return false
            }
            virtualDisplay = display
        }

        stateMachine.onProjectionStarted(dimensions.width, dimensions.height)
        return true
    }

    internal fun releaseProjection() {
        releaseProjectionInternal(fromSystemStop = false)
    }

    private fun handleCapturedContentResize(width: Int, height: Int) {
        val updatedDimensions: ScreenDimensions
        val shouldResizeParkedDisplay: Boolean
        synchronized(lock) {
            val dpi = currentDisplayDpi.takeIf { it > 0 } ?: _screenDimensions.value.densityDpi
            updatedDimensions = ScreenDimensions(width = width, height = height, densityDpi = dpi)
            _screenDimensions.value = updatedDimensions

            shouldResizeParkedDisplay = attachedSurface == null && virtualDisplay != null && !isReleasing
            if (shouldResizeParkedDisplay) {
                virtualDisplay?.resize(width, height, dpi)
                currentDisplayWidth = width
                currentDisplayHeight = height
                currentDisplayDpi = dpi
            }
        }
        if (shouldResizeParkedDisplay) {
            stateMachine.onContentResized(width, height)
        }
    }

    private fun releaseProjectionInternal(fromSystemStop: Boolean): (() -> Unit)? {
        val callbackToStopService: (() -> Unit)?
        synchronized(lock) {
            if (isReleasing) return null
            if (mediaProjection == null && virtualDisplay == null) {
                callbackToStopService = stopServiceCallback
                stopServiceCallback = null
                return if (fromSystemStop) callbackToStopService else null
            }

            isReleasing = true
            val projection = mediaProjection
            val display = virtualDisplay
            val callback = projectionCallback
            callbackToStopService = stopServiceCallback

            attachedSurface = null
            virtualDisplay = null
            mediaProjection = null
            projectionCallback = null
            stopServiceCallback = null
            currentDisplayWidth = 0
            currentDisplayHeight = 0
            currentDisplayDpi = 0

            runCatching { display?.setSurface(null) }
            runCatching { display?.release() }
            if (projection != null && callback != null) {
                runCatching { projection.unregisterCallback(callback) }
            }
            if (!fromSystemStop && projection != null) {
                runCatching { projection.stop() }
            }
            isReleasing = false
        }

        stateMachine.onProjectionStopped()
        return callbackToStopService
    }

    private companion object {
        const val VIRTUAL_DISPLAY_NAME = "CtrlVirtualDisplay"
    }
}
