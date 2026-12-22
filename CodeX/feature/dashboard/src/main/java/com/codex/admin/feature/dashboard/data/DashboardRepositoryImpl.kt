package com.codex.admin.feature.dashboard.data

import com.codex.admin.core.model.ActiveSession
import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.ServerStatus
import com.codex.admin.feature.dashboard.domain.repository.DashboardRepository
import com.codex.admin.feature.local_server.LocalServerController
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DashboardRepositoryImpl @Inject constructor(
    private val localServerController: LocalServerController
) : DashboardRepository {

    override fun observeServerStatus(): Flow<ServerStatus> =
        localServerController.serverStatus

    override fun observePairedDevices(): Flow<List<PairedDevice>> =
        localServerController.pairedDevices

    override fun observeActiveSessions(): Flow<List<ActiveSession>> =
        localServerController.activeSessions

    override fun startServer() {
        localServerController.startServer()
    }

    override fun stopServer() {
        localServerController.stopServer()
    }

    override fun refreshNetworkAddress() {
        localServerController.refreshNetworkAddress()
    }
}
