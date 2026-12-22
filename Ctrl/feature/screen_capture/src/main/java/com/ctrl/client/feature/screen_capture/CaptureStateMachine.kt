package com.ctrl.client.feature.screen_capture

import com.ctrl.client.core.model.CaptureSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe deterministic state machine for [CaptureSessionState] transitions.
 *
 * Ensures MediaProjection lifecycle transitions follow:
 * Idle -> AwaitingConsent -> ReadyPaused <-> Streaming -> Stopped.
 */
class CaptureStateMachine {

    private val lock = Any()
    private val _state = MutableStateFlow<CaptureSessionState>(CaptureSessionState.Idle)
    val state: StateFlow<CaptureSessionState> = _state.asStateFlow()

    /**
     * Marks that the UI has launched the OS MediaProjection consent dialog.
     */
    fun onConsentRequested(): Boolean = synchronized(lock) {
        when (_state.value) {
            is CaptureSessionState.Idle,
            is CaptureSessionState.Stopped,
            -> {
                _state.value = CaptureSessionState.AwaitingConsent
                true
            }
            else -> false
        }
    }

    /**
     * Reverts back to [CaptureSessionState.Idle] if the user dismissed or denied consent.
     */
    fun onConsentCancelled(): Boolean = synchronized(lock) {
        if (_state.value is CaptureSessionState.AwaitingConsent) {
            _state.value = CaptureSessionState.Idle
            true
        } else {
            false
        }
    }

    /**
     * Marks that MediaProjection consent succeeded and a single VirtualDisplay is parked with
     * `surface = null` (zero frame delivery, zero encoding overhead).
     */
    fun onProjectionStarted(screenWidth: Int, screenHeight: Int): Boolean = synchronized(lock) {
        if (screenWidth <= 0 || screenHeight <= 0) return@synchronized false
        when (_state.value) {
            is CaptureSessionState.Idle,
            is CaptureSessionState.AwaitingConsent,
            is CaptureSessionState.Stopped,
            -> {
                _state.value = CaptureSessionState.ReadyPaused(
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                )
                true
            }
            else -> false
        }
    }

    /**
     * Transitions from [CaptureSessionState.ReadyPaused] (or updates an active [CaptureSessionState.Streaming])
     * when a WebRTC encoding Surface is attached to the existing VirtualDisplay.
     */
    fun onStreamStarted(
        width: Int,
        height: Int,
        fps: Int,
        bitrateKbps: Int,
    ): Boolean = synchronized(lock) {
        if (width <= 0 || height <= 0 || fps <= 0 || bitrateKbps <= 0) return@synchronized false
        when (_state.value) {
            is CaptureSessionState.ReadyPaused,
            is CaptureSessionState.Streaming,
            -> {
                _state.value = CaptureSessionState.Streaming(
                    width = width,
                    height = height,
                    fps = fps,
                    bitrateKbps = bitrateKbps,
                )
                true
            }
            else -> false
        }
    }

    /**
     * Updates live FPS and bitrate telemetry while already streaming.
     */
    fun onStreamMetricsUpdated(fps: Int, bitrateKbps: Int): Boolean = synchronized(lock) {
        val current = _state.value as? CaptureSessionState.Streaming ?: return@synchronized false
        if (fps <= 0 || bitrateKbps <= 0) return@synchronized false
        _state.value = current.copy(fps = fps, bitrateKbps = bitrateKbps)
        true
    }

    /**
     * Updates streaming resolution (for example on device rotation) while streaming.
     */
    fun onStreamDimensionsUpdated(width: Int, height: Int): Boolean = synchronized(lock) {
        val current = _state.value as? CaptureSessionState.Streaming ?: return@synchronized false
        if (width <= 0 || height <= 0) return@synchronized false
        _state.value = current.copy(width = width, height = height)
        true
    }

    /**
     * Transitions from [CaptureSessionState.Streaming] back to [CaptureSessionState.ReadyPaused]
     * when the admin disconnects or sends StopStream. MediaProjection stays alive for zero-prompt reconnect.
     */
    fun onStreamPaused(screenWidth: Int, screenHeight: Int): Boolean = synchronized(lock) {
        if (screenWidth <= 0 || screenHeight <= 0) return@synchronized false
        when (_state.value) {
            is CaptureSessionState.Streaming,
            is CaptureSessionState.ReadyPaused,
            -> {
                _state.value = CaptureSessionState.ReadyPaused(
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                )
                true
            }
            else -> false
        }
    }

    /**
     * Updates the parked screen dimensions when captured content resizes while paused.
     */
    fun onContentResized(screenWidth: Int, screenHeight: Int): Boolean = synchronized(lock) {
        if (screenWidth <= 0 || screenHeight <= 0) return@synchronized false
        val current = _state.value
        if (current is CaptureSessionState.ReadyPaused) {
            _state.value = CaptureSessionState.ReadyPaused(
                screenWidth = screenWidth,
                screenHeight = screenHeight,
            )
            true
        } else {
            false
        }
    }

    /**
     * Transitions to [CaptureSessionState.Stopped] when the user stops sharing or the OS revokes projection.
     */
    fun onProjectionStopped(): Boolean = synchronized(lock) {
        when (_state.value) {
            is CaptureSessionState.Stopped -> false
            else -> {
                _state.value = CaptureSessionState.Stopped
                true
            }
        }
    }

    /**
     * Resets back to [CaptureSessionState.Idle].
     */
    fun reset() = synchronized(lock) {
        _state.value = CaptureSessionState.Idle
    }
}
