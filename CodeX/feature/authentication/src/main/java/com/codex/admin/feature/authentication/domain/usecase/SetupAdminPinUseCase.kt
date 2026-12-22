package com.codex.admin.feature.authentication.domain.usecase

import com.codex.admin.feature.authentication.domain.model.PinRules
import com.codex.admin.feature.authentication.domain.repository.AuthRepository
import javax.inject.Inject

class SetupAdminPinUseCase @Inject constructor(
    private val authRepository: AuthRepository
) {
    suspend operator fun invoke(pin: String, confirmPin: String): Result<Unit> {
        if (!PinRules.isValidPinFormat(pin)) {
            return Result.failure(IllegalArgumentException("PIN must be exactly 4 digits"))
        }
        if (pin != confirmPin) {
            return Result.failure(IllegalArgumentException("PINs do not match"))
        }
        return authRepository.setupPin(pin)
    }
}
