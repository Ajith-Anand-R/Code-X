package com.codex.admin.feature.dashboard.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codex.admin.core.model.ActiveSession
import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.ServerStatus
import com.codex.admin.feature.dashboard.domain.repository.DashboardRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class DashboardUiState(
    val serverStatus: ServerStatus = ServerStatus(),
    val pairedDevices: List<PairedDevice> = emptyList(),
    val activeSessions: List<ActiveSession> = emptyList()
) {
    val onlineCount: Int get() = pairedDevices.count { it.isOnline }
    val readyCount: Int get() = pairedDevices.count { it.isOnline && it.isSessionReady }
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val repository: DashboardRepository
) : ViewModel() {

    private var hasAutoStartedServer = false

    val uiState: StateFlow<DashboardUiState> = combine(
        repository.observeServerStatus(),
        repository.observePairedDevices(),
        repository.observeActiveSessions()
    ) { status, devices, sessions ->
        DashboardUiState(
            serverStatus = status,
            pairedDevices = devices,
            activeSessions = sessions
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DashboardUiState()
    )

    fun ensureServerStartedOnce() {
        if (!hasAutoStartedServer && !uiState.value.serverStatus.isRunning) {
            hasAutoStartedServer = true
            repository.startServer()
        }
    }

    fun toggleServer(enabled: Boolean) {
        hasAutoStartedServer = true
        if (enabled) {
            repository.startServer()
        } else {
            repository.stopServer()
        }
    }

    fun refreshNetworkAddress() {
        repository.refreshNetworkAddress()
    }
}
