package com.ctrl.client.feature.local_connection

import com.ctrl.client.core.model.ClientConnectionState
import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.core.security.HmacSigner
import com.ctrl.client.core.security.PinnedTlsSocketFactory
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CtrlWebSocketClientTest {

    private val baseClient = OkHttpClient()
    private val tlsFactory = PinnedTlsSocketFactory()
    private val hmacSigner = HmacSigner()
    private val adminDiscoverer = mockk<AdminDiscoverer>(relaxed = true) {
        every { discoveredAdmin } returns MutableStateFlow(null)
        every { isDiscovering } returns MutableStateFlow(false)
    }

    private fun createClient(): CtrlWebSocketClient = CtrlWebSocketClient(
        baseOkHttpClient = baseClient,
        pinnedTlsSocketFactory = tlsFactory,
        hmacSigner = hmacSigner,
        adminDiscoverer = adminDiscoverer
    )

    @Test
    fun `exponential backoff scales from 2s to 30s cap`() {
        assertEquals(2_000L, ReconnectBackoff.delayMsForAttempt(0))
        assertEquals(4_000L, ReconnectBackoff.delayMsForAttempt(1))
        assertEquals(8_000L, ReconnectBackoff.delayMsForAttempt(2))
        assertEquals(16_000L, ReconnectBackoff.delayMsForAttempt(3))
        assertEquals(30_000L, ReconnectBackoff.delayMsForAttempt(4))
        assertEquals(30_000L, ReconnectBackoff.delayMsForAttempt(10))
    }

    @Test
    fun `auth challenge sends valid HMAC AuthResponse and AuthOk stops NSD discovery`() {
        val client = createClient()
        val socket = mockk<WebSocket>(relaxed = true)
        val sentSlot = slot<String>()
        every { socket.send(capture(sentSlot)) } returns true

        val secret = "super-secret-device-key"
        val deviceId = "ctrl-dev-1"
        val deviceName = "Pixel 9"
        val nonce = "nonce-abc-123"

        client.handleIncomingMessage(
            webSocket = socket,
            deviceId = deviceId,
            deviceName = deviceName,
            deviceSecret = secret,
            message = SignalingMessage.AuthChallenge(nonce)
        )

        val decoded = SignalingMessage.decode(sentSlot.captured)
        assertTrue(decoded is SignalingMessage.AuthResponse)
        val authResp = decoded as SignalingMessage.AuthResponse
        assertEquals(deviceId, authResp.deviceId)
        assertEquals(deviceName, authResp.deviceName)
        assertTrue(hmacSigner.verifyAuthHmac(secret, nonce, deviceId, authResp.hmacHex))
        assertEquals(ClientConnectionState.Authenticating, client.connectionState.value)

        client.handleIncomingMessage(
            webSocket = socket,
            deviceId = deviceId,
            deviceName = deviceName,
            deviceSecret = secret,
            message = SignalingMessage.AuthOk("admin-1")
        )

        assertEquals(ClientConnectionState.Connected, client.connectionState.value)
        verify(exactly = 1) { adminDiscoverer.stopDiscovery() }
    }

    @Test
    fun `heartbeat ping replies with heartbeat pong`() {
        val client = createClient()
        val socket = mockk<WebSocket>(relaxed = true)
        val sentSlot = slot<String>()
        every { socket.send(capture(sentSlot)) } returns true

        client.handleIncomingMessage(
            webSocket = socket,
            deviceId = "d1",
            deviceName = "Phone",
            deviceSecret = "sec",
            message = SignalingMessage.HeartbeatPing(123456L)
        )

        val decoded = SignalingMessage.decode(sentSlot.captured)
        assertEquals(SignalingMessage.HeartbeatPong(123456L), decoded)
    }

    @Test
    fun `incoming signaling messages and DeviceUnpaired are emitted`() = runTest {
        val client = createClient()
        val socket = mockk<WebSocket>(relaxed = true)

        val nextStart = async(start = CoroutineStart.UNDISPATCHED) { client.incomingMessages.first() }
        client.handleIncomingMessage(
            webSocket = socket,
            deviceId = "d1",
            deviceName = "Phone",
            deviceSecret = "sec",
            message = SignalingMessage.StartStream(1080, 1920, 24, 3500)
        )
        assertTrue(nextStart.await() is SignalingMessage.StartStream)

        val nextUnpaired = async(start = CoroutineStart.UNDISPATCHED) { client.incomingMessages.first() }
        client.handleIncomingMessage(
            webSocket = socket,
            deviceId = "d1",
            deviceName = "Phone",
            deviceSecret = "sec",
            message = SignalingMessage.DeviceUnpaired("Removed by admin")
        )
        assertTrue(nextUnpaired.await() is SignalingMessage.DeviceUnpaired)
        assertEquals(ClientConnectionState.Disconnected, client.connectionState.value)
        verify { adminDiscoverer.stopDiscovery() }
    }
}
