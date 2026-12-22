package com.ctrl.client.feature.device_registration.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ctrl.client.core.model.PairedAdminInfo
import com.ctrl.client.feature.device_registration.domain.PairWithAdminUseCase
import com.ctrl.client.feature.device_registration.domain.RegistrationRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class RegistrationUiState(
    val deviceId: String = "",
    val deviceName: String = "",
    val isScannerOpen: Boolean = false,
    val isPasteDialogOpen: Boolean = false,
    val isPairing: Boolean = false,
    val errorMessage: String? = null,
    val pairedAdmin: PairedAdminInfo? = null,
)

@HiltViewModel
class RegistrationViewModel @Inject constructor(
    private val registrationRepository: RegistrationRepository,
    private val pairWithAdminUseCase: PairWithAdminUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        RegistrationUiState(deviceName = registrationRepository.getDeviceName())
    )
    val uiState: StateFlow<RegistrationUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val id = registrationRepository.getOrCreateDeviceId()
            _uiState.update { it.copy(deviceId = id) }
        }
        viewModelScope.launch {
            registrationRepository.pairedAdminFlow.collect { paired ->
                _uiState.update { it.copy(pairedAdmin = paired) }
            }
        }
    }

    fun onCameraPermissionResult(granted: Boolean) {
        if (granted) {
            _uiState.update { it.copy(isScannerOpen = true, errorMessage = null) }
        } else {
            _uiState.update {
                it.copy(
                    isScannerOpen = false,
                    errorMessage = "Camera permission denied. Use 'Enter / Paste Pairing Code' instead."
                )
            }
        }
    }

    fun closeScanner() {
        _uiState.update { it.copy(isScannerOpen = false) }
    }

    fun openPasteDialog() {
        _uiState.update { it.copy(isPasteDialogOpen = true, errorMessage = null) }
    }

    fun closePasteDialog() {
        _uiState.update { it.copy(isPasteDialogOpen = false) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun submitPairingPayload(rawInput: String) {
        if (_uiState.value.isPairing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isPairing = true, errorMessage = null) }
            val result = pairWithAdminUseCase(rawInput)
            result.fold(
                onSuccess = { paired ->
                    _uiState.update {
                        it.copy(
                            isPairing = false,
                            isScannerOpen = false,
                            isPasteDialogOpen = false,
                            pairedAdmin = paired,
                            errorMessage = null
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isPairing = false,
                            errorMessage = error.message ?: "Unable to pair with CodeX Admin"
                        )
                    }
                }
            )
        }
    }
}
