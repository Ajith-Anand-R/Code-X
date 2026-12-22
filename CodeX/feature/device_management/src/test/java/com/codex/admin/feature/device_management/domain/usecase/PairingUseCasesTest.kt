package com.codex.admin.feature.device_management.domain.usecase

import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.QrPairingPayload
import com.codex.admin.feature.device_management.domain.PairingPayloadCodec
import com.codex.admin.feature.device_management.domain.repository.DeviceManagementRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingUseCasesTest {

    @Test
    fun `CreateQrPairingSessionUseCase produces JSON, pairingCode, and ZXing matrix`() = runTest {
        val expectedPayload = QrPairingPayload(
            adminId = "admin-01",
            adminName = "CodeX Desk",
            host = "192.168.10.5",
            port = 8443,
            serviceName = "CodeX-admin0",
            certFingerprint = "ab".repeat(32),
            pairingToken = "token-123",
            expiresAtEpochMs = 1_750_000_300_000L
        )
        val fakeRepo = FakeDeviceManagementRepository(expectedPayload)
        val useCase = CreateQrPairingSessionUseCase(
            repository = fakeRepo,
            bitmapRenderer = QrBitmapRenderer { null }
        )

        val session = useCase(ttlMs = 300_000L, qrSizePx = 128).getOrThrow()

        assertEquals(expectedPayload, session.payload)
        assertEquals(PairingPayloadCodec.encodeJson(expectedPayload), session.qrJson)
        assertTrue(session.pairingCode.startsWith("CODEX:"))
        assertEquals(expectedPayload, PairingPayloadCodec.decodePairingCode(session.pairingCode))
        assertEquals(128, session.qrMatrix.width)
        assertEquals(128, session.qrMatrix.height)
    }

    @Test
    fun `RemoveDeviceUseCase delegates removal and fails on blank deviceId`() = runTest {
        val fakeRepo = FakeDeviceManagementRepository(
            QrPairingPayload("a", "n", "127.0.0.1", 8443, "svc", "fp", "tok", 1L)
        )
        val useCase = RemoveDeviceUseCase(fakeRepo)

        assertTrue(useCase("   ").isFailure)
        assertTrue(useCase("device-42").isSuccess)
        assertEquals(listOf("device-42"), fakeRepo.removedIds)
    }

    private class FakeDeviceManagementRepository(
        private val payload: QrPairingPayload
    ) : DeviceManagementRepository {
        val devicesFlow = MutableStateFlow<List<PairedDevice>>(emptyList())
        val removedIds = mutableListOf<String>()

        override fun observePairedDevices(): Flow<List<PairedDevice>> = devicesFlow

        override suspend fun createQrPairingPayload(ttlMs: Long): QrPairingPayload = payload

        override suspend fun removePairedDevice(deviceId: String) {
            removedIds.add(deviceId)
        }
    }
}
