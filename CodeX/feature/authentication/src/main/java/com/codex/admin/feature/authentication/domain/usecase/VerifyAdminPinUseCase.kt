package com.codex.admin.feature.authentication.domain.usecase

import com.codex.admin.feature.authentication.domain.model.PinRules
import com.codex.admin.feature.authentication.domain.model.PinVerifyResult
import com.codex.admin.feature.authentication.domain.repository.AuthRepository
import javax.inject.Inject

class VerifyAdminPinUseCase @Inject constructor(
    private val authRepository: AuthRepository
) {
    suspend operator fun invoke(pin: String): PinVerifyResult {
        if (!PinRules.isValidPinFormat(pin)) {
            return PinVerifyResult.InvalidPin(remainingAttempts = PinRules.MAX_FAILED_ATTEMPTS)
        }
        return authRepository.verifyPin(pin)
    }

    suspend fun changePin(currentPin: String, newPin: String, confirmNewPin: String): Result<Unit> {
        if (!PinRules.isValidPinFormat(newPin)) {
            return Result.failure(IllegalArgumentException("New PIN must be exactly 4 digits"))
        }
        if (newPin != confirmNewPin) {
            return Result.failure(IllegalArgumentException("New PINs do not match"))
        }
        return when (val result = authRepository.changePin(currentPin, newPin)) {
            is PinVerifyResult.Success -> Result.success(Unit)
            is PinVerifyResult.InvalidPin -> Result.failure(
                IllegalArgumentException("Incorrect current PIN (${result.remainingAttempts} attempts left)")
            )
            is PinVerifyResult.LockedOut -> Result.failure(
                IllegalStateException("Too many attempts. Try again in ${result.remainingSeconds}s")
            )
            is PinVerifyResult.NotConfigured -> Result.failure(
                IllegalStateException("Admin PIN is not configured")
            )
        }
    }
}
