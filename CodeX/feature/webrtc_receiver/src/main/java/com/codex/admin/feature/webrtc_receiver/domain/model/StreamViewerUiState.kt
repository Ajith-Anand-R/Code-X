package com.codex.admin.feature.webrtc_receiver.domain.model

import com.codex.admin.core.model.StreamQualityMetrics

/**
 * Connection lifecycle states for the CodeX screen viewer.
 */
sealed interface ViewerConnectionState {
    data object WaitingForDevice : ViewerConnectionState
    data object Connecting : ViewerConnectionState
    data object Streaming : ViewerConnectionState
    data class Stopped(val reason: String) : ViewerConnectionState
    data class Error(val message: String) : ViewerConnectionState
}

/**
 * UI state rendered by [com.codex.admin.feature.webrtc_receiver.ui.ScreenViewerScreen].
 */
data class StreamViewerUiState(
    val deviceId: String = "",
    val deviceName: String = "",
    val connectionState: ViewerConnectionState = ViewerConnectionState.WaitingForDevice,
    val metrics: StreamQualityMetrics = StreamQualityMetrics(),
    val isFullscreen: Boolean = false,
    val isStatsExpanded: Boolean = false,
    val hasFirstFrame: Boolean = false,
)
