package com.ctrl.client.feature.device_registration.domain

import com.ctrl.client.core.model.QrPairingPayload
import com.ctrl.client.core.model.SignalingJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class QrPayloadParserTest {

    private val parser = QrPayloadParser()

    private val samplePayload = QrPairingPayload(
        adminId = "admin-001",
        adminName = "Desk Admin",
        host = "192.168.1.42",
        port = 8443,
        serviceName = "CodeX-Desk",
        certFingerprint = "aa:bb:cc:dd:ee:ff",
        pairingToken = "tok-123456",
        expiresAtEpochMs = 2_000_000L
    )

    @Test
    fun `parses valid raw JSON payload`() {
        val json = SignalingJson.encodeToString(QrPairingPayload.serializer(), samplePayload)
        val result = parser.parse(json, nowEpochMs = 1_000_000L)

        assertTrue(result.isSuccess)
        assertEquals(samplePayload, result.getOrThrow())
    }

    @Test
    fun `parses valid Base64 payload with CODEX prefix`() {
        val json = SignalingJson.encodeToString(QrPairingPayload.serializer(), samplePayload)
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.toByteArray(StandardCharsets.UTF_8))

        val result = parser.parse("CODEX:$encoded", nowEpochMs = 1_000_000L)

        assertTrue(result.isSuccess)
        assertEquals(samplePayload, result.getOrThrow())
    }

    @Test
    fun `parses valid codex URI payload`() {
        val uri = "codex://pair?adminId=admin-001&adminName=Desk+Admin&host=192.168.1.42&port=8443" +
            "&serviceName=CodeX-Desk&certFingerprint=aa%3Abb&pairingToken=tok-123&expiresAtEpochMs=2000000"

        val result = parser.parse(uri, nowEpochMs = 1_000_000L)

        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertEquals("admin-001", parsed.adminId)
        assertEquals("Desk Admin", parsed.adminName)
        assertEquals("192.168.1.42", parsed.host)
        assertEquals(8443, parsed.port)
        assertEquals("aa:bb", parsed.certFingerprint)
    }

    @Test
    fun `rejects expired pairing payload`() {
        val json = SignalingJson.encodeToString(QrPairingPayload.serializer(), samplePayload)
        val result = parser.parse(json, nowEpochMs = 2_000_001L)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("expired", ignoreCase = true) == true)
    }

    @Test
    fun `rejects invalid port`() {
        val invalid = samplePayload.copy(port = 0)
        val json = SignalingJson.encodeToString(QrPairingPayload.serializer(), invalid)
        val result = parser.parse(json, nowEpochMs = 1_000_000L)

        assertTrue(result.isFailure)
    }

    @Test
    fun `rejects empty input`() {
        val result = parser.parse("   ", nowEpochMs = 1_000_000L)
        assertTrue(result.isFailure)
    }
}
