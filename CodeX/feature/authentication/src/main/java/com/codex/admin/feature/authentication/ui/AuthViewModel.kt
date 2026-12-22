package com.codex.admin.feature.authentication.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codex.admin.feature.authentication.domain.model.PinRules
import com.codex.admin.feature.authentication.domain.model.PinVerifyResult
import com.codex.admin.feature.authentication.domain.repository.AuthRepository
import com.codex.admin.feature.authentication.domain.usecase.SetupAdminPinUseCase
import com.codex.admin.feature.authentication.domain.usecase.VerifyAdminPinUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class AuthStep {
    LOADING,
    SETUP_CREATE,
    SETUP_CONFIRM,
    UNLOCK,
    CHANGE_VERIFY_CURRENT,
    CHANGE_NEW_PIN,
    CHANGE_CONFIRM_PIN
}

data class AuthUiState(
    val step: AuthStep = AuthStep.LOADING,
    val enteredPin: String = "",
    val errorMessage: String? = null,
    val errorTrigger: Int = 0,
    val isProcessing: Boolean = false,
    val lockoutSecondsRemaining: Int = 0,
    val isChangePinFlow: Boolean = false
) {
    val isLockedOut: Boolean get() = lockoutSecondsRemaining > 0
    val isKeypadEnabled: Boolean get() = step != AuthStep.LOADING && !isProcessing && !isLockedOut
}

sealed interface AuthEvent {
    data object Authenticated : AuthEvent
    data object PinChanged : AuthEvent
}

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val setupAdminPinUseCase: SetupAdminPinUseCase,
    private val verifyAdminPinUseCase: VerifyAdminPinUseCase,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val isChangePinRoute: Boolean = savedStateHandle.get<Boolean>(ARG_CHANGE_PIN) ?: false

    private val _uiState = MutableStateFlow(AuthUiState(isChangePinFlow = isChangePinRoute))
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AuthEvent>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<AuthEvent> = _events.asSharedFlow()

    private var pendingSetupPin: String = ""
    private var verifiedCurrentPin: String = ""
    private var countdownJob: Job? = null

    init {
        loadInitialState()
    }

    private fun loadInitialState() {
        viewModelScope.launch {
            val isConfigured = authRepository.isPinConfigured()
            val lockout = authRepository.getLockoutStatus()
            val initialStep = when {
                !isConfigured -> AuthStep.SETUP_CREATE
                isChangePinRoute -> AuthStep.CHANGE_VERIFY_CURRENT
                else -> AuthStep.UNLOCK
            }
            _uiState.update {
                it.copy(
                    step = initialStep,
                    lockoutSecondsRemaining = lockout.remainingCooldownSeconds,
                    isChangePinFlow = isChangePinRoute && isConfigured
                )
            }
            if (lockout.isLockedOut) {
                startLockoutCountdown(lockout.remainingCooldownSeconds)
            }
        }
    }

    fun onDigitPressed(digit: Char) {
        if (!digit.isDigit()) return
        val current = _uiState.value
        if (!current.isKeypadEnabled) return
        if (current.enteredPin.length >= PinRules.PIN_LENGTH) return

        val updatedPin = current.enteredPin + digit
        _uiState.update {
            it.copy(
                enteredPin = updatedPin,
                errorMessage = null
            )
        }

        if (updatedPin.length == PinRules.PIN_LENGTH) {
            onPinCompleted(updatedPin)
        }
    }

    fun onBackspacePressed() {
        val current = _uiState.value
        if (!current.isKeypadEnabled || current.enteredPin.isEmpty()) return
        _uiState.update {
            it.copy(
                enteredPin = current.enteredPin.dropLast(1),
                errorMessage = null
            )
        }
    }

    fun onClearPressed() {
        val current = _uiState.value
        if (!current.isKeypadEnabled) return
        _uiState.update {
            it.copy(enteredPin = "", errorMessage = null)
        }
    }

    private fun onPinCompleted(pin: String) {
        when (_uiState.value.step) {
            AuthStep.SETUP_CREATE -> {
                pendingSetupPin = pin
                _uiState.update {
                    it.copy(
                        step = AuthStep.SETUP_CONFIRM,
                        enteredPin = "",
                        errorMessage = null
                    )
                }
            }

            AuthStep.SETUP_CONFIRM -> submitSetupPin(confirmPin = pin)
            AuthStep.UNLOCK -> verifyUnlockPin(pin = pin)
            AuthStep.CHANGE_VERIFY_CURRENT -> verifyCurrentPinForChange(currentPin = pin)
            AuthStep.CHANGE_NEW_PIN -> {
                pendingSetupPin = pin
                _uiState.update {
                    it.copy(
                        step = AuthStep.CHANGE_CONFIRM_PIN,
                        enteredPin = "",
                        errorMessage = null
                    )
                }
            }

            AuthStep.CHANGE_CONFIRM_PIN -> submitChangePin(confirmNewPin = pin)
            AuthStep.LOADING -> Unit
        }
    }

    private fun submitSetupPin(confirmPin: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true) }
            val result = setupAdminPinUseCase(pin = pendingSetupPin, confirmPin = confirmPin)
            if (result.isSuccess) {
                pendingSetupPin = ""
                _uiState.update { it.copy(isProcessing = false, enteredPin = "") }
                _events.emit(AuthEvent.Authenticated)
            } else {
                pendingSetupPin = ""
                _uiState.update {
                    it.copy(
                        step = AuthStep.SETUP_CREATE,
                        isProcessing = false,
                        enteredPin = "",
                        errorMessage = result.exceptionOrNull()?.message ?: "PINs did not match. Try again.",
                        errorTrigger = it.errorTrigger + 1
                    )
                }
            }
        }
    }

    private fun verifyUnlockPin(pin: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true) }
            when (val result = verifyAdminPinUseCase(pin)) {
                is PinVerifyResult.Success -> {
                    _uiState.update { it.copy(isProcessing = false, enteredPin = "", errorMessage = null) }
                    _events.emit(AuthEvent.Authenticated)
                }

                is PinVerifyResult.InvalidPin -> {
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            enteredPin = "",
                            errorMessage = "Incorrect PIN. ${result.remainingAttempts} attempt(s) left.",
                            errorTrigger = it.errorTrigger + 1
                        )
                    }
                }

                is PinVerifyResult.LockedOut -> {
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            enteredPin = "",
                            errorMessage = "Too many failed attempts.",
                            errorTrigger = it.errorTrigger + 1,
                            lockoutSecondsRemaining = result.remainingSeconds
                        )
                    }
                    startLockoutCountdown(result.remainingSeconds)
                }

                is PinVerifyResult.NotConfigured -> {
                    _uiState.update {
                        it.copy(
                            step = AuthStep.SETUP_CREATE,
                            isProcessing = false,
                            enteredPin = "",
                            errorMessage = null
                        )
                    }
                }
            }
        }
    }

    private fun verifyCurrentPinForChange(currentPin: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true) }
            when (val result = verifyAdminPinUseCase(currentPin)) {
                is PinVerifyResult.Success -> {
                    verifiedCurrentPin = currentPin
                    _uiState.update {
                        it.copy(
                            step = AuthStep.CHANGE_NEW_PIN,
                            isProcessing = false,
                            enteredPin = "",
                            errorMessage = null
                        )
                    }
                }

                is PinVerifyResult.InvalidPin -> {
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            enteredPin = "",
                            errorMessage = "Incorrect current PIN. ${result.remainingAttempts} attempt(s) left.",
                            errorTrigger = it.errorTrigger + 1
                        )
                    }
                }

                is PinVerifyResult.LockedOut -> {
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            enteredPin = "",
                            errorMessage = "Too many failed attempts.",
                            errorTrigger = it.errorTrigger + 1,
                            lockoutSecondsRemaining = result.remainingSeconds
                        )
                    }
                    startLockoutCountdown(result.remainingSeconds)
                }

                is PinVerifyResult.NotConfigured -> {
                    _uiState.update {
                        it.copy(
                            step = AuthStep.SETUP_CREATE,
                            isProcessing = false,
                            enteredPin = ""
                        )
                    }
                }
            }
        }
    }

    private fun submitChangePin(confirmNewPin: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isProcessing = true) }
            val result = verifyAdminPinUseCase.changePin(
                currentPin = verifiedCurrentPin,
                newPin = pendingSetupPin,
                confirmNewPin = confirmNewPin
            )
            if (result.isSuccess) {
                verifiedCurrentPin = ""
                pendingSetupPin = ""
                _uiState.update { it.copy(isProcessing = false, enteredPin = "") }
                _events.emit(AuthEvent.PinChanged)
            } else {
                pendingSetupPin = ""
                _uiState.update {
                    it.copy(
                        step = AuthStep.CHANGE_NEW_PIN,
                        isProcessing = false,
                        enteredPin = "",
                        errorMessage = result.exceptionOrNull()?.message ?: "PINs did not match. Try again.",
                        errorTrigger = it.errorTrigger + 1
                    )
                }
            }
        }
    }

    private fun startLockoutCountdown(seconds: Int) {
        countdownJob?.cancel()
        if (seconds <= 0) return
        countdownJob = viewModelScope.launch {
            var remaining = seconds
            while (remaining > 0) {
                _uiState.update { it.copy(lockoutSecondsRemaining = remaining) }
                delay(1_000L)
                remaining -= 1
            }
            _uiState.update {
                it.copy(
                    lockoutSecondsRemaining = 0,
                    errorMessage = null
                )
            }
        }
    }

    companion object {
        const val ARG_CHANGE_PIN = "changePin"
    }
}
