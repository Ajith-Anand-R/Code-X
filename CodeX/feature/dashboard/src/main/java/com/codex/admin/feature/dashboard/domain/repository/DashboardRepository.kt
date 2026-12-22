package com.codex.admin.feature.dashboard.domain.repository

import com.codex.admin.core.model.ActiveSession
import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.ServerStatus
import kotlinx.coroutines.flow.Flow

interface DashboardRepository {
    fun observeServerStatus(): Flow<ServerStatus>
    fun observePairedDevices(): Flow<List<PairedDevice>>
    fun observeActiveSessions(): Flow<List<ActiveSession>>
    fun startServer()
    fun stopServer()
    fun refreshNetworkAddress()
}
