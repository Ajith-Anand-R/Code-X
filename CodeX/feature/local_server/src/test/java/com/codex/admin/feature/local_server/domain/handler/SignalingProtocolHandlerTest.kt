package com.codex.admin.feature.local_server.domain.handler

import com.codex.admin.core.model.SignalingJson
import com.codex.admin.core.model.SignalingMessage
import com.codex.admin.core.security.HmacAuthHelper
import com.codex.admin.core.security.InMemoryCryptoManager
import com.codex.admin.feature.local_server.domain.model.DeviceSignalingEvent
import com.codex.admin.feature.local_server.domain.repository.AdminIdentity
import com.codex.admin.feature.local_server.domain.repository.PairedDeviceStore
import com.codex.admin.feature.local_server.domain.repository.StoredPairedDevice
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SignalingProtocolHandlerTest {

    private lateinit var store: FakePairedDeviceStore
    private lateinit var cryptoManager: InMemoryCryptoManager
    private lateinit var hmacHelper: HmacAuthHelper
    private var nowMs: Long = 1_000_000L
    private lateinit var handler: SignalingProtocolHandler

    @Before
    fun setUp() {
        store = FakePairedDeviceStore()
        cryptoManager = InMemoryCryptoManager()
        hmacHelper = HmacAuthHelper()
        handler = SignalingProtocolHandler(
            pairedDeviceStore = store,
            cryptoManager = cryptoManager,
            hmacAuthHelper = hmacHelper,
            clock = { nowMs },
        )
    }

    @Test
    fun pairRequest_withValidOneTimeToken_succeedsAndConsumesToken() = runTest {
        val tokenSession = handler.createPairingToken()
        handler.onConnectionOpened("conn-1")

        val request = SignalingMessage.PairRequest(
            deviceId = "ctrl-dev-1",
            deviceName = "Pixel 9",
            model = "Pixel 9 Pro",
            pairingToken = tokenSession.token,
        )
        val result = handler.onMessageReceived("conn-1", SignalingJson.encode(request))

        assertEquals(1, result.replies.size)
        val accepted = result.replies.first() as SignalingMessage.PairAccepted
        assertEquals("admin-1", accepted.adminId)
        assertEquals("CodeX Desk", accepted.adminName)
        assertEquals(64, accepted.deviceSecret.length)

        val stored = store.getById("ctrl-dev-1")
        assertNotNull(stored)
        assertEquals(accepted.deviceSecret, cryptoManager.decrypt(stored!!.encryptedDeviceSecret))
        assertTrue(handler.deviceStates.value["ctrl-dev-1"]?.isOnline == true)
        assertNull(handler.getActivePairingToken())

        // Token cannot be reused by a second device
        handler.onConnectionOpened("conn-2")
        val reuseResult = handler.onMessageReceived(
            "conn-2",
            SignalingJson.encode(request.copy(deviceId = "ctrl-dev-2")),
        )
        assertTrue(reuseResult.replies.first() is SignalingMessage.PairRejected)
    }

    @Test
    fun pairRequest_withExpiredToken_isRejected() = runTest {
        val tokenSession = handler.createPairingToken(ttlMs = 300_000L)
        nowMs += 300_001L

        handler.onConnectionOpened("conn-1")
        val request = SignalingMessage.PairRequest(
            deviceId = "ctrl-dev-1",
            deviceName = "Pixel 9",
            model = "Pixel 9",
            pairingToken = tokenSession.token,
        )
        val result = handler.onMessageReceived("conn-1", SignalingJson.encode(request))

        val rejected = result.replies.first() as SignalingMessage.PairRejected
        assertTrue(rejected.reason.contains("expired", ignoreCase = true))
        assertNull(store.getById("ctrl-dev-1"))
    }

    @Test
    fun pairRequest_withWrongToken_isRejectedWithoutConsumingActiveToken() = runTest {
        val tokenSession = handler.createPairingToken()
        handler.onConnectionOpened("conn-1")

        val badRequest = SignalingMessage.PairRequest(
            deviceId = "ctrl-dev-1",
            deviceName = "Pixel 9",
            model = "Pixel 9",
            pairingToken = "wrong-token",
        )
        val badResult = handler.onMessageReceived("conn-1", SignalingJson.encode(badRequest))
        assertTrue(badResult.replies.first() is SignalingMessage.PairRejected)
        assertEquals(tokenSession.token, handler.getActivePairingToken()?.token)
    }

    @Test
    fun authResponse_withValidHmac_repliesAuthOkAndMarksOnline() = runTest {
        val secret = hmacHelper.generateSecretHex()
        store.savePairedDevice(
            StoredPairedDevice(
                deviceId = "ctrl-dev-1",
                deviceName = "Warehouse Tablet",
                model = "Galaxy Tab",
                encryptedDeviceSecret = cryptoManager.encrypt(secret),
                lastSeenEpochMs = 500L,
                pairedAtEpochMs = 100L,
            ),
        )

        val challenge = handler.onConnectionOpened("conn-1")
        val validHmac = hmacHelper.computeHmacSha256Hex(secret, "${challenge.nonce}:ctrl-dev-1")

        nowMs = 2_000_000L
        val authResult = handler.onMessageReceived(
            "conn-1",
            SignalingJson.encode(
                SignalingMessage.AuthResponse(
                    deviceId = "ctrl-dev-1",
                    deviceName = "Warehouse Tablet",
                    hmacHex = validHmac,
                ),
            ),
        )

        val ok = authResult.replies.first() as SignalingMessage.AuthOk
        assertEquals("admin-1", ok.adminId)
        assertTrue(handler.deviceStates.value["ctrl-dev-1"]?.isOnline == true)
        assertEquals(2_000_000L, store.getById("ctrl-dev-1")?.lastSeenEpochMs)
    }

    @Test
    fun authResponse_withInvalidHmacOrUnknownDevice_repliesAuthFailed() = runTest {
        val secret = hmacHelper.generateSecretHex()
        store.savePairedDevice(
            StoredPairedDevice(
                deviceId = "ctrl-dev-1",
                deviceName = "Tablet",
                model = "Tab",
                encryptedDeviceSecret = cryptoManager.encrypt(secret),
            ),
        )

        handler.onConnectionOpened("conn-1")
        val badHmacResult = handler.onMessageReceived(
            "conn-1",
            SignalingJson.encode(
                SignalingMessage.AuthResponse(
                    deviceId = "ctrl-dev-1",
                    deviceName = "Tablet",
                    hmacHex = "deadbeef",
                ),
            ),
        )
        assertTrue(badHmacResult.replies.first() is SignalingMessage.AuthFailed)
        assertFalse(handler.deviceStates.value["ctrl-dev-1"]?.isOnline == true)

        val unknownResult = handler.onMessageReceived(
            "conn-1",
            SignalingJson.encode(
                SignalingMessage.AuthResponse(
                    deviceId = "unknown-device",
                    deviceName = "Unknown",
                    hmacHex = "deadbeef",
                ),
            ),
        )
        assertTrue(unknownResult.replies.first() is SignalingMessage.AuthFailed)
    }

    @Test
    fun reconnect_supersedesPreviousSocketAndClosesOldConnection() = runTest {
        val secret = hmacHelper.generateSecretHex()
        store.savePairedDevice(
            StoredPairedDevice(
                deviceId = "ctrl-dev-1",
                deviceName = "Tablet",
                model = "Tab",
                encryptedDeviceSecret = cryptoManager.encrypt(secret),
            ),
        )

        val c1 = handler.onConnectionOpened("conn-1")
        handler.onMessageReceived(
            "conn-1",
            SignalingJson.encode(
                SignalingMessage.AuthResponse(
                    deviceId = "ctrl-dev-1",
                    deviceName = "Tablet",
                    hmacHex = hmacHelper.computeHmacSha256Hex(secret, "${c1.nonce}:ctrl-dev-1"),
                ),
            ),
        )

        val c2 = handler.onConnectionOpened("conn-2")
        val result2 = handler.onMessageReceived(
            "conn-2",
            SignalingJson.encode(
                SignalingMessage.AuthResponse(
                    deviceId = "ctrl-dev-1",
                    deviceName = "Tablet",
                    hmacHex = hmacHelper.computeHmacSha256Hex(secret, "${c2.nonce}:ctrl-dev-1"),
                ),
            ),
        )

        assertEquals("conn-1", result2.staleConnectionIdToClose)
        assertEquals("conn-2", handler.getConnectionIdForDevice("ctrl-dev-1"))

        // Closing superseded conn-1 must NOT mark conn-2 offline
        handler.onConnectionClosed("conn-1")
        assertTrue(handler.deviceStates.value["ctrl-dev-1"]?.isOnline == true)

        // Closing active conn-2 marks device offline
        handler.onConnectionClosed("conn-2")
        assertFalse(handler.deviceStates.value["ctrl-dev-1"]?.isOnline == true)
    }

    @Test
    fun authenticatedSignalingEvents_updateStateAndEmitToObservers() = runTest {
        val secret = hmacHelper.generateSecretHex()
        store.savePairedDevice(
            StoredPairedDevice(
                deviceId = "ctrl-dev-1",
                deviceName = "Phone",
                model = "Pixel",
                encryptedDeviceSecret = cryptoManager.encrypt(secret),
            ),
        )

        // Unauthenticated SessionReady is rejected
        handler.onConnectionOpened("conn-unauth")
        val unauthResult = handler.onMessageReceived(
            "conn-unauth",
            SignalingJson.encode(SignalingMessage.SessionReady(1080, 2400)),
        )
        assertTrue(unauthResult.replies.first() is SignalingMessage.AuthFailed)

        // Authenticate on conn-1
        val challenge = handler.onConnectionOpened("conn-1")
        handler.onMessageReceived(
            "conn-1",
            SignalingJson.encode(
                SignalingMessage.AuthResponse(
                    deviceId = "ctrl-dev-1",
                    deviceName = "Phone",
                    hmacHex = hmacHelper.computeHmacSha256Hex(secret, "${challenge.nonce}:ctrl-dev-1"),
                ),
            ),
        )

        val nextEvent = async(start = CoroutineStart.UNDISPATCHED) { handler.incomingEvents.first() }
        handler.onMessageReceived(
            "conn-1",
            SignalingJson.encode(SignalingMessage.SessionReady(1080, 2400)),
        )
        val emitted = nextEvent.await()
        assertEquals(
            DeviceSignalingEvent("ctrl-dev-1", SignalingMessage.SessionReady(1080, 2400)),
            emitted,
        )

        val state = handler.deviceStates.value["ctrl-dev-1"]!!
        assertTrue(state.isSessionReady)
        assertEquals(1080, state.screenWidth)
        assertEquals(2400, state.screenHeight)
        assertEquals(1080, store.getById("ctrl-dev-1")?.lastScreenWidth)

        // Heartbeat ping returns pong
        val pingRes = handler.onMessageReceived(
            "conn-1",
            SignalingJson.encode(SignalingMessage.HeartbeatPing(123456L)),
        )
        assertEquals(SignalingMessage.HeartbeatPong(123456L), pingRes.replies.first())

        // Revoking clears state and returns connection id
        val revokedConn = handler.onDeviceRevoked("ctrl-dev-1")
        assertEquals("conn-1", revokedConn)
        assertNull(handler.deviceStates.value["ctrl-dev-1"])
    }

    private class FakePairedDeviceStore : PairedDeviceStore {
        private val devices = LinkedHashMap<String, StoredPairedDevice>()

        override suspend fun getById(deviceId: String): StoredPairedDevice? = devices[deviceId]

        override suspend fun savePairedDevice(device: StoredPairedDevice) {
            devices[device.deviceId] = device
        }

        override suspend fun updateLastSeen(deviceId: String, lastSeenEpochMs: Long) {
            devices[deviceId]?.let {
                devices[deviceId] = it.copy(lastSeenEpochMs = lastSeenEpochMs)
            }
        }

        override suspend fun updateScreenResolution(
            deviceId: String,
            screenWidth: Int,
            screenHeight: Int,
            lastSeenEpochMs: Long,
        ) {
            devices[deviceId]?.let {
                devices[deviceId] = it.copy(
                    lastScreenWidth = screenWidth,
                    lastScreenHeight = screenHeight,
                    lastSeenEpochMs = lastSeenEpochMs,
                )
            }
        }

        override suspend fun deleteById(deviceId: String) {
            devices.remove(deviceId)
        }

        override suspend fun getAdminIdentity(): AdminIdentity = AdminIdentity(
            adminId = "admin-1",
            adminName = "CodeX Desk",
        )
    }
}
