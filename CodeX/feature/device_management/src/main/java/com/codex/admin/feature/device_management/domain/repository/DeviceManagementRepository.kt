package com.codex.admin.feature.device_management.domain.repository

import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.QrPairingPayload
import kotlinx.coroutines.flow.Flow

interface DeviceManagementRepository {
    fun observePairedDevices(): Flow<List<PairedDevice>>
    suspend fun createQrPairingPayload(ttlMs: Long): QrPairingPayload
    suspend fun removePairedDevice(deviceId: String)
}
