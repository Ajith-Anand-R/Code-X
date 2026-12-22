package com.ctrl.client.feature.session_management.ui

import android.content.Intent
import androidx.lifecycle.ViewModel
import com.ctrl.client.feature.session_management.SessionCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class CtrlDashboardViewModel @Inject constructor(
    private val sessionCoordinator: SessionCoordinator,
) : ViewModel() {

    val uiState: StateFlow<SessionCoordinatorState> = sessionCoordinator.state

    fun onBeforeRequestMediaProjection(): Boolean =
        sessionCoordinator.onBeforeRequestMediaProjection()

    fun onMediaProjectionResult(resultCode: Int, data: Intent?) {
        sessionCoordinator.onMediaProjectionConsentResult(resultCode, data)
    }

    fun onStopScreenSharing() {
        sessionCoordinator.stopScreenSharing()
    }

    fun onReconnect() {
        sessionCoordinator.reconnectNow()
    }

    fun onUnpair() {
        sessionCoordinator.unpair()
    }
}
