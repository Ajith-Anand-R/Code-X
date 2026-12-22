package com.ctrl.client.feature.device_registration.ui

import com.ctrl.client.core.model.PairedAdminInfo
import com.ctrl.client.feature.device_registration.domain.PairWithAdminUseCase
import com.ctrl.client.feature.device_registration.domain.RegistrationRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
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
class RegistrationViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val pairedFlow = MutableStateFlow<PairedAdminInfo?>(null)
    private lateinit var repository: RegistrationRepository
    private lateinit var pairWithAdminUseCase: PairWithAdminUseCase

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        repository = mockk(relaxed = true) {
            every { pairedAdminFlow } returns pairedFlow
            every { getDeviceName() } returns "Pixel Test"
            coEvery { getOrCreateDeviceId() } returns "dev-uuid-123"
        }
        pairWithAdminUseCase = mockk()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initializes deviceId and deviceName from repository`() = runTest {
        val vm = RegistrationViewModel(repository, pairWithAdminUseCase)
        advanceUntilIdle()

        assertEquals("dev-uuid-123", vm.uiState.value.deviceId)
        assertEquals("Pixel Test", vm.uiState.value.deviceName)
    }

    @Test
    fun `camera permission granted opens scanner and denied sets error`() = runTest {
        val vm = RegistrationViewModel(repository, pairWithAdminUseCase)
        advanceUntilIdle()

        vm.onCameraPermissionResult(true)
        assertTrue(vm.uiState.value.isScannerOpen)
        assertNull(vm.uiState.value.errorMessage)

        vm.onCameraPermissionResult(false)
        assertFalse(vm.uiState.value.isScannerOpen)
        assertNotNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `submitPairingPayload updates pairedAdmin and closes dialogs on success`() = runTest {
        val paired = PairedAdminInfo(
            deviceId = "dev-uuid-123",
            adminId = "admin-1",
            adminName = "Desk",
            host = "192.168.1.50",
            port = 8443,
            serviceName = "CodeX",
            certFingerprint = "0".repeat(64),
            pairedAtEpochMs = 1000L
        )
        coEvery { pairWithAdminUseCase(any()) } returns Result.success(paired)

        val vm = RegistrationViewModel(repository, pairWithAdminUseCase)
        vm.openPasteDialog()
        vm.submitPairingPayload("{\"dummy\":1}")
        advanceUntilIdle()

        assertEquals(paired, vm.uiState.value.pairedAdmin)
        assertFalse(vm.uiState.value.isPasteDialogOpen)
        assertFalse(vm.uiState.value.isPairing)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `submitPairingPayload surfaces error on failure`() = runTest {
        coEvery { pairWithAdminUseCase(any()) } returns Result.failure(IllegalArgumentException("Invalid QR"))

        val vm = RegistrationViewModel(repository, pairWithAdminUseCase)
        vm.submitPairingPayload("bad")
        advanceUntilIdle()

        assertNull(vm.uiState.value.pairedAdmin)
        assertEquals("Invalid QR", vm.uiState.value.errorMessage)
    }
}
