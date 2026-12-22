package com.ctrl.client.feature.device_registration.domain

import com.ctrl.client.core.model.PairedAdminInfo
import com.ctrl.client.core.model.QrPairingPayload
import com.ctrl.client.core.model.SignalingJson
import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.feature.local_connection.CtrlSignalingClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairWithAdminUseCaseTest {

    private val parser = QrPayloadParser()
    private val repository = mockk<RegistrationRepository>(relaxed = true) {
        coEvery { getOrCreateDeviceId() } returns "dev-123"
        every { getDeviceName() } returns "Pixel 9"
        every { getDeviceModel() } returns "Google Pixel 9"
    }
    private val signalingClient = mockk<CtrlSignalingClient>()

    private val useCase = PairWithAdminUseCase(parser, repository, signalingClient)

    @Test
    fun `parses QR payload, pairs via WSS, and persists pairing`() = runTest {
        val futureExpiry = System.currentTimeMillis() + 60_000L
        val payload = QrPairingPayload(
            adminId = "admin-1",
            adminName = "Desk",
            host = "192.168.1.25",
            port = 8443,
            serviceName = "CodeX",
            certFingerprint = "a".repeat(64),
            pairingToken = "tok-xyz",
            expiresAtEpochMs = futureExpiry
        )
        val rawJson = SignalingJson.encodeToString(QrPairingPayload.serializer(), payload)
        val expectedInfo = PairedAdminInfo(
            deviceId = "dev-123",
            adminId = "admin-1",
            adminName = "Desk",
            host = "192.168.1.25",
            port = 8443,
            serviceName = "CodeX",
            certFingerprint = "a".repeat(64),
            pairedAtEpochMs = 1234L
        )

        coEvery {
            signalingClient.pairWithAdmin(payload, "dev-123", "Pixel 9", "Google Pixel 9")
        } returns Result.success(
            SignalingMessage.PairAccepted("admin-1", "Desk", "secret-hex")
        )
        coEvery {
            repository.savePairedAdmin(payload, "admin-1", "Desk", "secret-hex")
        } returns expectedInfo

        val result = useCase(rawJson)

        assertTrue(result.isSuccess)
        assertEquals(expectedInfo, result.getOrThrow())
        coVerify(exactly = 1) {
            repository.savePairedAdmin(payload, "admin-1", "Desk", "secret-hex")
        }
    }

    @Test
    fun `returns failure without opening WSS when QR payload is invalid`() = runTest {
        val result = useCase("not-a-valid-payload")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { signalingClient.pairWithAdmin(any(), any(), any(), any()) }
    }
}
