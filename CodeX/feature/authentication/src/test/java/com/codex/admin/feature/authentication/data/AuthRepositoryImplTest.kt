package com.codex.admin.feature.authentication.data

import com.codex.admin.core.database.AdminAuthDao
import com.codex.admin.core.database.AdminCredentialEntity
import com.codex.admin.core.security.PinHasher
import com.codex.admin.feature.authentication.domain.model.PinVerifyResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRepositoryImplTest {

    @Test
    fun `setupPin hashes PIN and verifyPin succeeds with constant-time check`() = runTest {
        val dao = InMemoryAdminAuthDao()
        var now = 10_000L
        val repo = AuthRepositoryImpl(dao, PinHasher(), AuthClock { now })

        assertFalse(repo.isPinConfigured())
        assertTrue(repo.setupPin("4826").isSuccess)
        assertTrue(repo.isPinConfigured())

        assertEquals(PinVerifyResult.Success, repo.verifyPin("4826"))
        val wrongResult = repo.verifyPin("1111")
        assertTrue(wrongResult is PinVerifyResult.InvalidPin)
        assertEquals(4, (wrongResult as PinVerifyResult.InvalidPin).remainingAttempts)
    }

    @Test
    fun `5 failed attempts enforce 30 second lockout and expire cleanly`() = runTest {
        val dao = InMemoryAdminAuthDao()
        var now = 50_000L
        val repo = AuthRepositoryImpl(dao, PinHasher(), AuthClock { now })
        repo.setupPin("9012")

        repeat(4) { index ->
            val res = repo.verifyPin("0000")
            assertEquals(PinVerifyResult.InvalidPin(4 - index), res)
        }

        val fifth = repo.verifyPin("0000")
        assertEquals(PinVerifyResult.LockedOut(30), fifth)

        // Even correct PIN is rejected while locked out
        now += 10_000L
        val duringLockout = repo.verifyPin("9012")
        assertEquals(PinVerifyResult.LockedOut(20), duringLockout)

        // After 30 seconds have elapsed, correct PIN unlocks and resets state
        now += 20_000L
        assertEquals(PinVerifyResult.Success, repo.verifyPin("9012"))
        assertEquals(0, repo.getLockoutStatus().failedAttempts)
        assertFalse(repo.getLockoutStatus().isLockedOut)
    }

    @Test
    fun `changePin verifies current PIN before updating hash`() = runTest {
        val dao = InMemoryAdminAuthDao()
        var now = 1_000L
        val repo = AuthRepositoryImpl(dao, PinHasher(), AuthClock { now })
        repo.setupPin("1357")

        val badChange = repo.changePin("9999", "2468")
        assertEquals(PinVerifyResult.InvalidPin(4), badChange)
        assertEquals(PinVerifyResult.Success, repo.verifyPin("1357"))

        val goodChange = repo.changePin("1357", "2468")
        assertEquals(PinVerifyResult.Success, goodChange)
        assertTrue(repo.verifyPin("1357") is PinVerifyResult.InvalidPin)
        assertEquals(PinVerifyResult.Success, repo.verifyPin("2468"))
    }

    private class InMemoryAdminAuthDao : AdminAuthDao {
        private val flow = MutableStateFlow<AdminCredentialEntity?>(null)

        override fun observeCredential(): Flow<AdminCredentialEntity?> = flow

        override suspend fun getCredential(): AdminCredentialEntity? = flow.value

        override suspend fun upsertCredential(credential: AdminCredentialEntity) {
            flow.value = credential
        }

        override suspend fun updatePin(
            pinHashBase64: String,
            pinSaltBase64: String,
            updatedAtEpochMs: Long
        ) {
            flow.value = flow.value?.copy(
                pinHashBase64 = pinHashBase64,
                pinSaltBase64 = pinSaltBase64,
                failedAttempts = 0,
                lockoutUntilEpochMs = 0L,
                updatedAtEpochMs = updatedAtEpochMs
            )
        }

        override suspend fun updateLockoutState(
            failedAttempts: Int,
            lockoutUntilEpochMs: Long,
            updatedAtEpochMs: Long
        ) {
            flow.value = flow.value?.copy(
                failedAttempts = failedAttempts,
                lockoutUntilEpochMs = lockoutUntilEpochMs,
                updatedAtEpochMs = updatedAtEpochMs
            )
        }

        override suspend fun clear() {
            flow.value = null
        }
    }
}
