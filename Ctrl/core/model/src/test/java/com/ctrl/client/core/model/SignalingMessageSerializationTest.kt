package com.ctrl.client.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalingMessageSerializationTest {

    @Test
    fun `all 18 signaling messages roundtrip with explicit type discriminator`() {
        val messages = listOf(
            SignalingMessage.PairRequest("dev-1", "Pixel", "Pixel 9", "tok-123"),
            SignalingMessage.PairAccepted("adm-1", "Workstation", "sec-abc"),
            SignalingMessage.PairRejected("Invalid token"),
            SignalingMessage.AuthChallenge("nonce-xyz"),
            SignalingMessage.AuthResponse("dev-1", "Pixel", "deadbeef"),
            SignalingMessage.AuthOk("adm-1"),
            SignalingMessage.AuthFailed("Bad HMAC"),
            SignalingMessage.SessionReady(1080, 2400),
            SignalingMessage.SessionStopped("User stopped"),
            SignalingMessage.StartStream(1080, 1920, 24, 3500),
            SignalingMessage.StopStream("Admin closed"),
            SignalingMessage.SdpOffer("v=0\r\no=- 1 2 IN IP4 127.0.0.1"),
            SignalingMessage.SdpAnswer("v=0\r\no=- 3 4 IN IP4 127.0.0.1"),
            SignalingMessage.IceCandidateMsg("0", 0, "candidate:1 1 UDP 2122260223 192.168.1.10 50000 typ host"),
            SignalingMessage.QualityFeedback(18L, 0.25f),
            SignalingMessage.DeviceUnpaired("Revoked by admin"),
            SignalingMessage.HeartbeatPing(1700000000000L),
            SignalingMessage.HeartbeatPong(1700000000001L),
        )

        val expectedTypes = listOf(
            "PairRequest",
            "PairAccepted",
            "PairRejected",
            "AuthChallenge",
            "AuthResponse",
            "AuthOk",
            "AuthFailed",
            "SessionReady",
            "SessionStopped",
            "StartStream",
            "StopStream",
            "SdpOffer",
            "SdpAnswer",
            "IceCandidateMsg",
            "QualityFeedback",
            "DeviceUnpaired",
            "HeartbeatPing",
            "HeartbeatPong",
        )

        messages.zip(expectedTypes).forEach { (message, expectedType) ->
            val encoded = SignalingMessage.encode(message)
            assertTrue("Expected type=$expectedType in $encoded", encoded.contains("\"type\":\"$expectedType\""))
            val decoded = SignalingMessage.decode(encoded)
            assertEquals(message, decoded)
        }
    }

    @Test
    fun `ignores unknown keys when decoding signaling messages`() {
        val raw = """{"type":"AuthOk","adminId":"adm-42","extraField":"ignored"}"""
        val decoded = SignalingMessage.decode(raw)
        assertEquals(SignalingMessage.AuthOk("adm-42"), decoded)
    }

    @Test
    fun `qr pairing payload serialization and expiry check`() {
        val payload = QrPairingPayload(
            adminId = "admin-1",
            adminName = "Studio PC",
            host = "192.168.1.40",
            port = 8443,
            serviceName = "CodeX-Studio",
            certFingerprint = "a".repeat(64),
            pairingToken = "token-999",
            expiresAtEpochMs = 2_000L,
        )
        val json = SignalingJson.encodeToString(QrPairingPayload.serializer(), payload)
        val decoded = SignalingJson.decodeFromString(QrPairingPayload.serializer(), json)
        assertEquals(payload, decoded)
        assertFalse(decoded.isExpired(nowEpochMs = 1_500L))
        assertTrue(decoded.isExpired(nowEpochMs = 2_001L))
    }
}
