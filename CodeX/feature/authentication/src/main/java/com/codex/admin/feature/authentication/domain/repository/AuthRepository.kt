package com.codex.admin.feature.authentication.domain.repository

import com.codex.admin.feature.authentication.domain.model.LockoutStatus
import com.codex.admin.feature.authentication.domain.model.PinVerifyResult
import kotlinx.coroutines.flow.Flow

interface AuthRepository {
    fun observeIsPinConfigured(): Flow<Boolean>
    suspend fun isPinConfigured(): Boolean
    suspend fun setupPin(pin: String): Result<Unit>
    suspend fun verifyPin(pin: String): PinVerifyResult
    suspend fun changePin(currentPin: String, newPin: String): PinVerifyResult
    suspend fun getLockoutStatus(): LockoutStatus
}
