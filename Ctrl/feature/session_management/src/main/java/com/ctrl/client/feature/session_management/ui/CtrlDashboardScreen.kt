package com.ctrl.client.feature.session_management.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun CtrlDashboardScreen(
    onRequestScreenCapture: (onResult: (resultCode: Int, data: Intent?) -> Unit) -> Unit,
    onUnpaired: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CtrlDashboardViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.isPairingLoaded, uiState.pairedAdmin) {
        if (uiState.isPairingLoaded && uiState.pairedAdmin == null) {
            onUnpaired()
        }
    }

    CtrlDashboardContent(
        state = uiState,
        onStartScreenSharing = {
            if (viewModel.onBeforeRequestMediaProjection()) {
                onRequestScreenCapture { resultCode, data ->
                    viewModel.onMediaProjectionResult(resultCode, data)
                }
            }
        },
        onStopScreenSharing = viewModel::onStopScreenSharing,
        onReconnect = viewModel::onReconnect,
        onUnpairConfirm = viewModel::onUnpair,
        modifier = modifier
    )
}
