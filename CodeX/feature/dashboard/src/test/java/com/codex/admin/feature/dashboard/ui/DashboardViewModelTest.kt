package com.codex.admin.feature.dashboard.ui

import com.codex.admin.core.model.ActiveSession
import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.QualityTier
import com.codex.admin.core.model.ServerStatus
import com.codex.admin.core.model.StreamQualityMetrics
import com.codex.admin.feature.dashboard.domain.repository.DashboardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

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
    fun `uiState combines server status, paired devices, and active sessions`() = runTest(testDispatcher) {
        val repo = FakeDashboardRepository()
        val viewModel = DashboardViewModel(repo)
        val collectJob = backgroundScope.launch { viewModel.uiState.collect() }

        repo.serverStatusFlow.value = ServerStatus(
            isRunning = true,
            hostIp = "192.168.1.25",
            port = 8443,
            serviceName = "CodeX-abc",
            certFingerprint = "aa".repeat(32)
        )
        repo.devicesFlow.value = listOf(
            PairedDevice("d1", "Phone A", "Pixel 9", isOnline = true, isSessionReady = true),
            PairedDevice("d2", "Phone B", "Galaxy S24", isOnline = false, isSessionReady = false)
        )
        repo.sessionsFlow.value = listOf(
            ActiveSession(
                deviceId = "d1",
                deviceName = "Phone A",
                startedAtEpochMs = 1000L,
                metrics = StreamQualityMetrics(
                    fps = 24,
                    width = 1080,
                    height = 1920,
                    bitrateKbps = 2800,
                    tier = QualityTier.GOOD
                )
            )
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.serverStatus.isRunning)
        assertEquals("192.168.1.25", state.serverStatus.hostIp)
        assertEquals(2, state.pairedDevices.size)
        assertEquals(1, state.onlineCount)
        assertEquals(1, state.readyCount)
        assertEquals(1, state.activeSessions.size)
        collectJob.cancel()
    }

    @Test
    fun `toggleServer and ensureServerStartedOnce invoke repository start and stop`() = runTest(testDispatcher) {
        val repo = FakeDashboardRepository()
        val viewModel = DashboardViewModel(repo)
        val collectJob = backgroundScope.launch { viewModel.uiState.collect() }
        advanceUntilIdle()

        viewModel.ensureServerStartedOnce()
        viewModel.ensureServerStartedOnce()
        advanceUntilIdle()
        assertEquals(1, repo.startCount)
        assertTrue(viewModel.uiState.value.serverStatus.isRunning)

        viewModel.toggleServer(false)
        advanceUntilIdle()
        assertEquals(1, repo.stopCount)
        assertFalse(viewModel.uiState.value.serverStatus.isRunning)

        viewModel.toggleServer(true)
        advanceUntilIdle()
        assertEquals(2, repo.startCount)
        assertTrue(viewModel.uiState.value.serverStatus.isRunning)
        collectJob.cancel()
    }

    private class FakeDashboardRepository : DashboardRepository {
        val serverStatusFlow = MutableStateFlow(ServerStatus())
        val devicesFlow = MutableStateFlow<List<PairedDevice>>(emptyList())
        val sessionsFlow = MutableStateFlow<List<ActiveSession>>(emptyList())
        var startCount = 0
        var stopCount = 0
        var refreshCount = 0

        override fun observeServerStatus(): Flow<ServerStatus> = serverStatusFlow
        override fun observePairedDevices(): Flow<List<PairedDevice>> = devicesFlow
        override fun observeActiveSessions(): Flow<List<ActiveSession>> = sessionsFlow

        override fun startServer() {
            startCount += 1
            serverStatusFlow.value = serverStatusFlow.value.copy(isRunning = true, hostIp = "192.168.1.10")
        }

        override fun stopServer() {
            stopCount += 1
            serverStatusFlow.value = serverStatusFlow.value.copy(isRunning = false)
        }

        override fun refreshNetworkAddress() {
            refreshCount += 1
        }
    }
}
