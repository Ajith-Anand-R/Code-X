package com.codex.admin.feature.authentication.data

import android.os.Build
import com.codex.admin.core.database.AdminAuthDao
import com.codex.admin.core.database.AdminCredentialEntity
import com.codex.admin.core.security.PinHasher
import com.codex.admin.feature.authentication.domain.model.LockoutStatus
import com.codex.admin.feature.authentication.domain.model.PinRules
import com.codex.admin.feature.authentication.domain.model.PinVerifyResult
import com.codex.admin.feature.authentication.domain.repository.AuthRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepositoryImpl @Inject constructor(
    private val adminAuthDao: AdminAuthDao,
    private val pinHasher: PinHasher,
    private val clockMs: AuthClock
) : AuthRepository {

    override fun observeIsPinConfigured(): Flow<Boolean> =
        adminAuthDao.observeCredential().map { it != null }

    override suspend fun isPinConfigured(): Boolean =
        adminAuthDao.getCredential() != null

    override suspend fun setupPin(pin: String): Result<Unit> = runCatching {
        require(pinHasher.isValidPinFormat(pin)) { "PIN must be exactly 4 digits" }
        val now = clockMs.nowEpochMs()
        val hashed = pinHasher.hashPin(pin)
        val existing = adminAuthDao.getCredential()
        val adminName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "CodeX Admin"
        val entity = AdminCredentialEntity(
            id = AdminCredentialEntity.SINGLETON_ROW_ID,
            adminId = existing?.adminId ?: UUID.randomUUID().toString(),
            adminName = existing?.adminName ?: adminName,
            pinHashBase64 = hashed.hashBase64,
            pinSaltBase64 = hashed.saltBase64,
            failedAttempts = 0,
            lockoutUntilEpochMs = 0L,
            createdAtEpochMs = existing?.createdAtEpochMs ?: now,
            updatedAtEpochMs = now
        )
        adminAuthDao.upsertCredential(entity)
    }

    override suspend fun verifyPin(pin: String): PinVerifyResult {
        val credential = adminAuthDao.getCredential() ?: return PinVerifyResult.NotConfigured
        val now = clockMs.nowEpochMs()

        if (credential.lockoutUntilEpochMs > now) {
            return PinVerifyResult.LockedOut(remainingSeconds(credential.lockoutUntilEpochMs, now))
        }

        val isValid = pinHasher.verifyPin(
            pin = pin,
            saltBase64 = credential.pinSaltBase64,
            expectedHashBase64 = credential.pinHashBase64
        )

        if (isValid) {
            if (credential.failedAttempts != 0 || credential.lockoutUntilEpochMs != 0L) {
                adminAuthDao.updateLockoutState(
                    failedAttempts = 0,
                    lockoutUntilEpochMs = 0L,
                    updatedAtEpochMs = now
                )
            }
            return PinVerifyResult.Success
        }

        val baseAttempts = if (credential.lockoutUntilEpochMs in 1..now) {
            0
        } else {
            credential.failedAttempts
        }
        val nextAttempts = baseAttempts + 1
        return if (nextAttempts >= PinRules.MAX_FAILED_ATTEMPTS) {
            val lockoutUntil = now + PinRules.LOCKOUT_DURATION_MS
            adminAuthDao.updateLockoutState(
                failedAttempts = 0,
                lockoutUntilEpochMs = lockoutUntil,
                updatedAtEpochMs = now
            )
            PinVerifyResult.LockedOut((PinRules.LOCKOUT_DURATION_MS / 1000L).toInt())
        } else {
            adminAuthDao.updateLockoutState(
                failedAttempts = nextAttempts,
                lockoutUntilEpochMs = 0L,
                updatedAtEpochMs = now
            )
            PinVerifyResult.InvalidPin(remainingAttempts = PinRules.MAX_FAILED_ATTEMPTS - nextAttempts)
        }
    }

    override suspend fun changePin(currentPin: String, newPin: String): PinVerifyResult {
        return when (val verifyResult = verifyPin(currentPin)) {
            is PinVerifyResult.Success -> {
                val hashed = pinHasher.hashPin(newPin)
                adminAuthDao.updatePin(
                    pinHashBase64 = hashed.hashBase64,
                    pinSaltBase64 = hashed.saltBase64,
                    updatedAtEpochMs = clockMs.nowEpochMs()
                )
                PinVerifyResult.Success
            }
            else -> verifyResult
        }
    }

    override suspend fun getLockoutStatus(): LockoutStatus {
        val credential = adminAuthDao.getCredential() ?: return LockoutStatus()
        val now = clockMs.nowEpochMs()
        return if (credential.lockoutUntilEpochMs > now) {
            LockoutStatus(
                failedAttempts = PinRules.MAX_FAILED_ATTEMPTS,
                remainingCooldownSeconds = remainingSeconds(credential.lockoutUntilEpochMs, now)
            )
        } else {
            LockoutStatus(
                failedAttempts = if (credential.lockoutUntilEpochMs > 0L) 0 else credential.failedAttempts,
                remainingCooldownSeconds = 0
            )
        }
    }

    private fun remainingSeconds(untilEpochMs: Long, nowEpochMs: Long): Int =
        ((untilEpochMs - nowEpochMs + 999L) / 1000L).toInt().coerceAtLeast(1)
}

fun interface AuthClock {
    fun nowEpochMs(): Long
}
