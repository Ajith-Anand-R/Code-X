package com.codex.admin.feature.authentication.ui

import androidx.lifecycle.SavedStateHandle
import com.codex.admin.feature.authentication.domain.model.LockoutStatus
import com.codex.admin.feature.authentication.domain.model.PinRules
import com.codex.admin.feature.authentication.domain.model.PinVerifyResult
import com.codex.admin.feature.authentication.domain.repository.AuthRepository
import com.codex.admin.feature.authentication.domain.usecase.SetupAdminPinUseCase
import com.codex.admin.feature.authentication.domain.usecase.VerifyAdminPinUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `first launch enters setup flow and completes when confirmed`() = runTest(testDispatcher) {
        val repo = FakeAuthRepository(configuredPin = null)
        val viewModel = createViewModel(repo)
        advanceUntilIdle()

        assertEquals(AuthStep.SETUP_CREATE, viewModel.uiState.value.step)

        val events = mutableListOf<AuthEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testDispatcher.scheduler)) {
            viewModel.events.collect { events.add(it) }
        }

        enterPin(viewModel, "1234")
        assertEquals(AuthStep.SETUP_CONFIRM, viewModel.uiState.value.step)
        assertEquals("", viewModel.uiState.value.enteredPin)

        enterPin(viewModel, "1234")
        advanceUntilIdle()

        assertTrue(repo.isPinConfigured())
        assertEquals(listOf(AuthEvent.Authenticated), events)
        job.cancel()
    }

    @Test
    fun `setup mismatch returns to SETUP_CREATE with error`() = runTest(testDispatcher) {
        val repo = FakeAuthRepository(configuredPin = null)
        val viewModel = createViewModel(repo)
        advanceUntilIdle()

        enterPin(viewModel, "1234")
        assertEquals(AuthStep.SETUP_CONFIRM, viewModel.uiState.value.step)

        enterPin(viewModel, "9999")
        advanceUntilIdle()

        assertEquals(AuthStep.SETUP_CREATE, viewModel.uiState.value.step)
        assertNotNull(viewModel.uiState.value.errorMessage)
        assertFalse(repo.isPinConfigured())
    }

    @Test
    fun `5 failed attempts trigger 30s lockout countdown and unlock after cooldown`() = runTest(testDispatcher) {
        val repo = FakeAuthRepository(
            configuredPin = "2580",
            nowProvider = { 1_000L + testDispatcher.scheduler.currentTime }
        )
        val viewModel = createViewModel(repo)
        advanceUntilIdle()

        assertEquals(AuthStep.UNLOCK, viewModel.uiState.value.step)

        repeat(4) { attempt ->
            enterPin(viewModel, "0000")
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isLockedOut)
            assertTrue(
                viewModel.uiState.value.errorMessage?.contains("${4 - attempt}") == true
            )
        }

        // 5th failed attempt triggers 30s lockout
        enterPin(viewModel, "0000")
        // Advance just enough for verifyUnlockPin coroutine to emit lockout without exhausting 30s ticker
        testDispatcher.scheduler.runCurrent()

        assertTrue(viewModel.uiState.value.isLockedOut)
        assertFalse(viewModel.uiState.value.isKeypadEnabled)
        assertEquals(30, viewModel.uiState.value.lockoutSecondsRemaining)

        // Advance 10 seconds -> 20s left
        advanceTimeBy(10_000L)
        testDispatcher.scheduler.runCurrent()
        assertEquals(20, viewModel.uiState.value.lockoutSecondsRemaining)

        // Advance remaining 20 seconds -> unlocked keypad
        advanceTimeBy(20_000L)
        testDispatcher.scheduler.runCurrent()
        assertFalse(viewModel.uiState.value.isLockedOut)
        assertTrue(viewModel.uiState.value.isKeypadEnabled)
        assertNull(viewModel.uiState.value.errorMessage)

        // Correct PIN now succeeds
        val events = mutableListOf<AuthEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testDispatcher.scheduler)) {
            viewModel.events.collect { events.add(it) }
        }
        enterPin(viewModel, "2580")
        advanceUntilIdle()
        assertEquals(listOf(AuthEvent.Authenticated), events)
        job.cancel()
    }

    @Test
    fun `change pin flow verifies current pin and updates to new pin`() = runTest(testDispatcher) {
        val repo = FakeAuthRepository(configuredPin = "1111")
        val viewModel = createViewModel(
            repo = repo,
            savedStateHandle = SavedStateHandle(mapOf(AuthViewModel.ARG_CHANGE_PIN to true))
        )
        advanceUntilIdle()

        assertEquals(AuthStep.CHANGE_VERIFY_CURRENT, viewModel.uiState.value.step)

        val events = mutableListOf<AuthEvent>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testDispatcher.scheduler)) {
            viewModel.events.collect { events.add(it) }
        }

        enterPin(viewModel, "1111")
        advanceUntilIdle()
        assertEquals(AuthStep.CHANGE_NEW_PIN, viewModel.uiState.value.step)

        enterPin(viewModel, "4321")
        assertEquals(AuthStep.CHANGE_CONFIRM_PIN, viewModel.uiState.value.step)

        enterPin(viewModel, "4321")
        advanceUntilIdle()

        assertEquals("4321", repo.storedPin)
        assertEquals(listOf(AuthEvent.PinChanged), events)
        job.cancel()
    }

    private fun enterPin(viewModel: AuthViewModel, pin: String) {
        pin.forEach { viewModel.onDigitPressed(it) }
    }

    private fun createViewModel(
        repo: AuthRepository,
        savedStateHandle: SavedStateHandle = SavedStateHandle()
    ): AuthViewModel = AuthViewModel(
        authRepository = repo,
        setupAdminPinUseCase = SetupAdminPinUseCase(repo),
        verifyAdminPinUseCase = VerifyAdminPinUseCase(repo),
        savedStateHandle = savedStateHandle
    )

    private class FakeAuthRepository(
        configuredPin: String?,
        private val nowProvider: () -> Long = { 1_000L }
    ) : AuthRepository {
        var storedPin: String? = configuredPin
        private val configuredFlow = MutableStateFlow(configuredPin != null)
        private var failedAttempts = 0
        private var lockedUntilMs = 0L

        override fun observeIsPinConfigured(): Flow<Boolean> = configuredFlow

        override suspend fun isPinConfigured(): Boolean = storedPin != null

        override suspend fun setupPin(pin: String): Result<Unit> {
            storedPin = pin
            failedAttempts = 0
            lockedUntilMs = 0L
            configuredFlow.value = true
            return Result.success(Unit)
        }

        override suspend fun verifyPin(pin: String): PinVerifyResult {
            val currentPin = storedPin ?: return PinVerifyResult.NotConfigured
            val nowMs = nowProvider()
            if (nowMs < lockedUntilMs) {
                val secs = ((lockedUntilMs - nowMs + 999L) / 1000L).toInt()
                return PinVerifyResult.LockedOut(secs)
            }
            return if (pin == currentPin) {
                failedAttempts = 0
                PinVerifyResult.Success
            } else {
                failedAttempts += 1
                if (failedAttempts >= PinRules.MAX_FAILED_ATTEMPTS) {
                    failedAttempts = 0
                    lockedUntilMs = nowMs + PinRules.LOCKOUT_DURATION_MS
                    PinVerifyResult.LockedOut((PinRules.LOCKOUT_DURATION_MS / 1000L).toInt())
                } else {
                    PinVerifyResult.InvalidPin(PinRules.MAX_FAILED_ATTEMPTS - failedAttempts)
                }
            }
        }

        override suspend fun changePin(currentPin: String, newPin: String): PinVerifyResult {
            return when (val verify = verifyPin(currentPin)) {
                is PinVerifyResult.Success -> {
                    storedPin = newPin
                    PinVerifyResult.Success
                }
                else -> verify
            }
        }

        override suspend fun getLockoutStatus(): LockoutStatus {
            val nowMs = nowProvider()
            val remaining = if (nowMs < lockedUntilMs) {
                ((lockedUntilMs - nowMs + 999L) / 1000L).toInt()
            } else {
                0
            }
            return LockoutStatus(failedAttempts = failedAttempts, remainingCooldownSeconds = remaining)
        }
    }
}
