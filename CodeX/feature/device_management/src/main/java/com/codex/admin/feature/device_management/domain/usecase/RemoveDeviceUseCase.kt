package com.codex.admin.feature.device_management.domain.usecase

import com.codex.admin.feature.device_management.domain.repository.DeviceManagementRepository
import javax.inject.Inject

class RemoveDeviceUseCase @Inject constructor(
    private val repository: DeviceManagementRepository
) {
    suspend operator fun invoke(deviceId: String): Result<Unit> = runCatching {
        require(deviceId.isNotBlank()) { "deviceId must not be blank" }
        repository.removePairedDevice(deviceId)
    }
}
