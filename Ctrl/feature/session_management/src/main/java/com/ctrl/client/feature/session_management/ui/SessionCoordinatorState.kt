package com.ctrl.client.feature.session_management.ui

import com.ctrl.client.core.model.CaptureSessionState
import com.ctrl.client.core.model.ClientConnectionState
import com.ctrl.client.core.model.PairedAdminInfo

enum class ConnectionStatusLabel {
    CONNECTED,
    RECONNECTING,
    OFFLINE
}

data class SessionCoordinatorState(
    val connectionState: ClientConnectionState = ClientConnectionState.Disconnected,
    val captureState: CaptureSessionState = CaptureSessionState.Idle,
    val pairedAdmin: PairedAdminInfo? = null,
    val isPairingLoaded: Boolean = false,
    val deviceId: String = "",
    val activeHost: String? = null,
    val activePort: Int? = null,
    val isAdminViewing: Boolean = false,
    val lastError: String? = null,
) {
    val connectionStatusLabel: ConnectionStatusLabel
        get() = when (connectionState) {
            is ClientConnectionState.Connected -> ConnectionStatusLabel.CONNECTED
            is ClientConnectionState.Discovering,
            is ClientConnectionState.Connecting,
            is ClientConnectionState.Authenticating -> ConnectionStatusLabel.RECONNECTING
            is ClientConnectionState.Error ->
                if (pairedAdmin != null) ConnectionStatusLabel.RECONNECTING else ConnectionStatusLabel.OFFLINE
            is ClientConnectionState.Disconnected -> ConnectionStatusLabel.OFFLINE
        }

    val isSharingActive: Boolean
        get() = captureState is CaptureSessionState.ReadyPaused ||
            captureState is CaptureSessionState.Streaming
}
