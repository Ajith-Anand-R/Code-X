package com.codex.admin.feature.device_management.data

import com.codex.admin.core.database.PairedDeviceDao
import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.QrPairingPayload
import com.codex.admin.feature.device_management.domain.repository.DeviceManagementRepository
import com.codex.admin.feature.local_server.LocalServerController
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeviceManagementRepositoryImpl @Inject constructor(
    private val localServerController: LocalServerController,
    private val pairedDeviceDao: PairedDeviceDao
) : DeviceManagementRepository {

    override fun observePairedDevices(): Flow<List<PairedDevice>> =
        localServerController.pairedDevices

    override suspend fun createQrPairingPayload(ttlMs: Long): QrPairingPayload =
        localServerController.createQrPairingPayload(ttlMs)

    override suspend fun removePairedDevice(deviceId: String) {
        pairedDeviceDao.deleteById(deviceId)
        localServerController.revokeDevice(deviceId)
    }
}
