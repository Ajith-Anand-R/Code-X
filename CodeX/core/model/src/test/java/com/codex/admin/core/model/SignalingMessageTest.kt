package com.codex.admin.core.model

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalingMessageTest {

    @Test
    fun `all signaling messages roundtrip with expected type discriminator`() {
        val cases: List<Pair<String, SignalingMessage>> = listOf(
            "PairRequest" to SignalingMessage.PairRequest("dev-1", "Pixel 9", "Pixel 9", "tok-abc"),
            "PairAccepted" to SignalingMessage.PairAccepted("adm-1", "Workstation", "sec-123"),
            "PairRejected" to SignalingMessage.PairRejected("Invalid token"),
            "AuthChallenge" to SignalingMessage.AuthChallenge("nonce-xyz"),
            "AuthResponse" to SignalingMessage.AuthResponse("dev-1", "Pixel 9", "deadbeef"),
            "AuthOk" to SignalingMessage.AuthOk("adm-1"),
            "AuthFailed" to SignalingMessage.AuthFailed("Bad HMAC"),
            "SessionReady" to SignalingMessage.SessionReady(1080, 2400),
            "SessionStopped" to SignalingMessage.SessionStopped("User stopped"),
            "StartStream" to SignalingMessage.StartStream(1080, 1920, 24, 3500),
            "StopStream" to SignalingMessage.StopStream("Admin closed"),
            "SdpOffer" to SignalingMessage.SdpOffer("v=0...offer"),
            "SdpAnswer" to SignalingMessage.SdpAnswer("v=0...answer"),
            "IceCandidateMsg" to SignalingMessage.IceCandidateMsg("0", 0, "candidate:1"),
            "QualityFeedback" to SignalingMessage.QualityFeedback(18L, 0.5f),
            "DeviceUnpaired" to SignalingMessage.DeviceUnpaired("Revoked"),
            "HeartbeatPing" to SignalingMessage.HeartbeatPing(1700000001000L),
            "HeartbeatPong" to SignalingMessage.HeartbeatPong(1700000001050L),
        )

        for ((expectedType, message) in cases) {
            val encoded = SignalingJson.encode(message)
            val jsonElement = SignalingJson.json.parseToJsonElement(encoded).jsonObject
            assertEquals(expectedType, jsonElement["type"]?.jsonPrimitive?.content)

            val decoded = SignalingJson.decode(encoded)
            assertEquals(message, decoded)
        }
    }

    @Test
    fun `decode ignores unknown json keys`() {
        val raw = """{"type":"AuthOk","adminId":"admin-42","extraFutureField":true}"""
        val decoded = SignalingJson.decode(raw)
        assertTrue(decoded is SignalingMessage.AuthOk)
        assertEquals("admin-42", (decoded as SignalingMessage.AuthOk).adminId)
    }

    @Test
    fun `qr pairing payload serializes and deserializes cleanly`() {
        val payload = QrPairingPayload(
            adminId = "admin-1",
            adminName = "CodeX Desk",
            host = "192.168.1.50",
            port = 8443,
            serviceName = "CodeX-admin1",
            certFingerprint = "0123456789abcdef".repeat(4),
            pairingToken = "token-123",
            expiresAtEpochMs = 1700000300000L,
        )
        val encoded = SignalingJson.json.encodeToString(QrPairingPayload.serializer(), payload)
        val decoded = SignalingJson.json.decodeFromString(QrPairingPayload.serializer(), encoded)
        assertEquals(payload, decoded)
    }
}
