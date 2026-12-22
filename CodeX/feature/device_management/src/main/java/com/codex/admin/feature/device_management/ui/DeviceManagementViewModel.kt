package com.codex.admin.feature.device_management.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codex.admin.core.model.PairedDevice
import com.codex.admin.feature.device_management.di.DeviceClock
import com.codex.admin.feature.device_management.domain.model.QrPairingSession
import com.codex.admin.feature.device_management.domain.repository.DeviceManagementRepository
import com.codex.admin.feature.device_management.domain.usecase.CreateQrPairingSessionUseCase
import com.codex.admin.feature.device_management.domain.usecase.RemoveDeviceUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DeviceManagementUiState(
    val devices: List<PairedDevice> = emptyList(),
    val showQrDialog: Boolean = false,
    val qrSession: QrPairingSession? = null,
    val qrRemainingSeconds: Int = 0,
    val isGeneratingQr: Boolean = false,
    val qrErrorMessage: String? = null,
    val devicePendingRemoval: PairedDevice? = null,
    val isRemovingDevice: Boolean = false,
    val actionMessage: String? = null
) {
    val isQrExpired: Boolean
        get() = qrSession != null && qrRemainingSeconds <= 0
}

@HiltViewModel
class DeviceManagementViewModel @Inject constructor(
    private val repository: DeviceManagementRepository,
    private val createQrPairingSessionUseCase: CreateQrPairingSessionUseCase,
    private val removeDeviceUseCase: RemoveDeviceUseCase,
    private val clock: DeviceClock
) : ViewModel() {

    private val _uiState = MutableStateFlow(DeviceManagementUiState())
    val uiState: StateFlow<DeviceManagementUiState> = _uiState.asStateFlow()

    private var expiryJob: Job? = null

    init {
        viewModelScope.launch {
            repository.observePairedDevices().collect { devices ->
                _uiState.update { it.copy(devices = devices) }
            }
        }
    }

    fun openQrPairing() {
        _uiState.update { it.copy(showQrDialog = true, qrErrorMessage = null) }
        generateQrSession()
    }

    fun dismissQrPairing() {
        expiryJob?.cancel()
        _uiState.update {
            it.copy(
                showQrDialog = false,
                qrSession = null,
                qrRemainingSeconds = 0,
                qrErrorMessage = null
            )
        }
    }

    fun generateQrSession() {
        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingQr = true, qrErrorMessage = null) }
            val result = createQrPairingSessionUseCase()
            result.onSuccess { session ->
                val remaining = ((session.expiresAtEpochMs - clock.nowEpochMs() + 999L) / 1000L)
                    .toInt()
                    .coerceAtLeast(0)
                _uiState.update {
                    it.copy(
                        isGeneratingQr = false,
                        qrSession = session,
                        qrRemainingSeconds = remaining,
                        qrErrorMessage = null
                    )
                }
                startExpiryTicker(session.expiresAtEpochMs)
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isGeneratingQr = false,
                        qrErrorMessage = error.message ?: "Failed to create QR pairing session"
                    )
                }
            }
        }
    }

    fun requestRemoveDevice(device: PairedDevice) {
        _uiState.update { it.copy(devicePendingRemoval = device) }
    }

    fun dismissRemoveDialog() {
        _uiState.update { it.copy(devicePendingRemoval = null) }
    }

    fun confirmRemoveDevice() {
        val device = _uiState.value.devicePendingRemoval ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isRemovingDevice = true) }
            val result = removeDeviceUseCase(device.deviceId)
            _uiState.update {
                it.copy(
                    isRemovingDevice = false,
                    devicePendingRemoval = null,
                    actionMessage = if (result.isSuccess) {
                        "Removed ${device.deviceName}"
                    } else {
                        result.exceptionOrNull()?.message ?: "Failed to remove device"
                    }
                )
            }
        }
    }

    fun clearActionMessage() {
        _uiState.update { it.copy(actionMessage = null) }
    }

    private fun startExpiryTicker(expiresAtEpochMs: Long) {
        expiryJob?.cancel()
        expiryJob = viewModelScope.launch {
            while (true) {
                val remainingMs = expiresAtEpochMs - clock.nowEpochMs()
                val remainingSec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(0)
                _uiState.update { it.copy(qrRemainingSeconds = remainingSec) }
                if (remainingSec <= 0) break
                delay(1_000L)
            }
        }
    }

    override fun onCleared() {
        expiryJob?.cancel()
        super.onCleared()
    }
}
