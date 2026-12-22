package com.codex.admin.feature.authentication.domain.model

sealed interface PinVerifyResult {
    data object Success : PinVerifyResult
    data class InvalidPin(val remainingAttempts: Int) : PinVerifyResult
    data class LockedOut(val remainingSeconds: Int) : PinVerifyResult
    data object NotConfigured : PinVerifyResult
}

data class LockoutStatus(
    val failedAttempts: Int = 0,
    val remainingCooldownSeconds: Int = 0
) {
    val isLockedOut: Boolean get() = remainingCooldownSeconds > 0
}

object PinRules {
    const val PIN_LENGTH = 4
    const val MAX_FAILED_ATTEMPTS = 5
    const val LOCKOUT_DURATION_MS = 30_000L

    fun isValidPinFormat(pin: String): Boolean =
        pin.length == PIN_LENGTH && pin.all { it.isDigit() }
}
