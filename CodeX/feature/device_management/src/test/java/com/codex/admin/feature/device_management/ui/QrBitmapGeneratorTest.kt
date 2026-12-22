package com.codex.admin.feature.device_management.ui

import com.codex.admin.core.model.QrPairingPayload
import com.codex.admin.feature.device_management.domain.PairingPayloadCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrBitmapGeneratorTest {

    @Test
    fun `encodeMatrix produces square ZXing QR matrix with dark and light modules`() {
        val payload = QrPairingPayload(
            adminId = "admin-123",
            adminName = "Pixel Admin",
            host = "192.168.1.42",
            port = 8443,
            serviceName = "_codex-ctrl._tcp.",
            certFingerprint = "a1b2c3d4".repeat(8),
            pairingToken = "tok-998877",
            expiresAtEpochMs = 1_800_000_000_000L
        )
        val json = PairingPayloadCodec.encodeJson(payload)
        val matrix = QrBitmapGenerator.encodeMatrix(
            content = json,
            sizePx = 256,
            darkColor = 0xFF000000.toInt(),
            lightColor = 0xFFFFFFFF.toInt()
        )

        assertEquals(256, matrix.width)
        assertEquals(256, matrix.height)
        assertEquals(256 * 256, matrix.pixels.size)
        assertTrue(matrix.pixels.any { it == 0xFF000000.toInt() })
        assertTrue(matrix.pixels.any { it == 0xFFFFFFFF.toInt() })
    }

    @Test
    fun `encodePairingCode produces CODEX base64url string that round-trips cleanly`() {
        val payload = QrPairingPayload(
            adminId = "admin-xyz",
            adminName = "CodeX Tablet",
            host = "10.0.0.15",
            port = 8443,
            serviceName = "_codex-ctrl._tcp.",
            certFingerprint = "0f".repeat(32),
            pairingToken = "deadbeef1234",
            expiresAtEpochMs = 1_900_000_000_000L
        )

        val code = PairingPayloadCodec.encodePairingCode(payload)
        assertTrue(code.startsWith("CODEX:"))
        assertEquals(payload, PairingPayloadCodec.decodePairingCode(code))
    }
}
