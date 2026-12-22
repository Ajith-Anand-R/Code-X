package com.codex.admin.feature.device_management.ui

import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.QrPairingPayload
import com.codex.admin.feature.device_management.di.DeviceClock
import com.codex.admin.feature.device_management.domain.repository.DeviceManagementRepository
import com.codex.admin.feature.device_management.domain.usecase.CreateQrPairingSessionUseCase
import com.codex.admin.feature.device_management.domain.usecase.QrBitmapRenderer
import com.codex.admin.feature.device_management.domain.usecase.RemoveDeviceUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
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
class DeviceManagementViewModelTest {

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
    fun `openQrPairing generates session and counts down expiry`() = runTest(testDispatcher) {
        var now = 1_000_000L
        val repo = FakeRepo(nowProvider = { now })
        val viewModel = DeviceManagementViewModel(
            repository = repo,
            createQrPairingSessionUseCase = CreateQrPairingSessionUseCase(repo, QrBitmapRenderer { null }),
            removeDeviceUseCase = RemoveDeviceUseCase(repo),
            clock = DeviceClock { now }
        )

        viewModel.openQrPairing()
        testDispatcher.scheduler.runCurrent()

        assertTrue(viewModel.uiState.value.showQrDialog)
        assertNotNull(viewModel.uiState.value.qrSession)
        assertEquals(300, viewModel.uiState.value.qrRemainingSeconds)
        assertFalse(viewModel.uiState.value.isQrExpired)

        now += 120_000L
        advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()
        assertEquals(180, viewModel.uiState.value.qrRemainingSeconds)

        now += 180_000L
        advanceTimeBy(1_000L)
        testDispatcher.scheduler.runCurrent()
        assertEquals(0, viewModel.uiState.value.qrRemainingSeconds)
        assertTrue(viewModel.uiState.value.isQrExpired)

        viewModel.dismissQrPairing()
    }

    @Test
    fun `confirmRemoveDevice removes device and clears dialog`() = runTest(testDispatcher) {
        val device = PairedDevice(
            deviceId = "ctrl-1",
            deviceName = "Warehouse Phone",
            model = "Pixel 8",
            isOnline = true
        )
        val repo = FakeRepo(initialDevices = listOf(device), nowProvider = { 10_000L })
        val viewModel = DeviceManagementViewModel(
            repository = repo,
            createQrPairingSessionUseCase = CreateQrPairingSessionUseCase(repo, QrBitmapRenderer { null }),
            removeDeviceUseCase = RemoveDeviceUseCase(repo),
            clock = DeviceClock { 10_000L }
        )
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.devices.size)

        viewModel.requestRemoveDevice(device)
        assertEquals(device, viewModel.uiState.value.devicePendingRemoval)

        viewModel.confirmRemoveDevice()
        advanceUntilIdle()

        assertNull(viewModel.uiState.value.devicePendingRemoval)
        assertTrue(viewModel.uiState.value.devices.isEmpty())
    }

    private class FakeRepo(
        initialDevices: List<PairedDevice> = emptyList(),
        private val nowProvider: () -> Long
    ) : DeviceManagementRepository {
        private val devicesFlow = MutableStateFlow(initialDevices)

        override fun observePairedDevices(): Flow<List<PairedDevice>> = devicesFlow

        override suspend fun createQrPairingPayload(ttlMs: Long): QrPairingPayload {
            return QrPairingPayload(
                adminId = "admin-1",
                adminName = "CodeX",
                host = "192.168.1.50",
                port = 8443,
                serviceName = "CodeX-admin1",
                certFingerprint = "cd".repeat(32),
                pairingToken = "tok-${nowProvider()}",
                expiresAtEpochMs = nowProvider() + ttlMs
            )
        }

        override suspend fun removePairedDevice(deviceId: String) {
            devicesFlow.value = devicesFlow.value.filterNot { it.deviceId == deviceId }
        }
    }
}
