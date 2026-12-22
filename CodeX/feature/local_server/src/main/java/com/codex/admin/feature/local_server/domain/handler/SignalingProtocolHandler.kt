package com.codex.admin.feature.local_server.domain.handler

import com.codex.admin.core.model.SignalingJson
import com.codex.admin.core.model.SignalingMessage
import com.codex.admin.core.security.CryptoManager
import com.codex.admin.core.security.HmacAuthHelper
import com.codex.admin.feature.local_server.domain.model.DeviceRuntimeState
import com.codex.admin.feature.local_server.domain.model.DeviceSignalingEvent
import com.codex.admin.feature.local_server.domain.model.PairingTokenSession
import com.codex.admin.feature.local_server.domain.repository.PairedDeviceStore
import com.codex.admin.feature.local_server.domain.repository.StoredPairedDevice
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure-Kotlin state machine and authentication coordinator for the CodeX WSS signaling channel.
 *
 * Handles one-time QR pairing tokens (5-min default TTL), HMAC-SHA256 challenge/response
 * authentication, runtime device presence tracking, and routing of WebRTC/session events.
 */
@Singleton
class SignalingProtocolHandler internal constructor(
    private val pairedDeviceStore: PairedDeviceStore,
    private val cryptoManager: CryptoManager,
    private val hmacAuthHelper: HmacAuthHelper,
    private val clock: () -> Long,
) {

    @Inject
    constructor(
        pairedDeviceStore: PairedDeviceStore,
        cryptoManager: CryptoManager,
        hmacAuthHelper: HmacAuthHelper,
    ) : this(
        pairedDeviceStore = pairedDeviceStore,
        cryptoManager = cryptoManager,
        hmacAuthHelper = hmacAuthHelper,
        clock = System::currentTimeMillis,
    )

    private data class ConnectionSession(
        val connectionId: String,
        val nonce: String,
        @Volatile var deviceId: String? = null,
        @Volatile var isAuthenticated: Boolean = false,
    )

    data class ProtocolHandleResult(
        val replies: List<SignalingMessage> = emptyList(),
        val staleConnectionIdToClose: String? = null,
    )

    private val tokenLock = Any()
    private var activePairingToken: PairingTokenSession? = null

    private val sessions = ConcurrentHashMap<String, ConnectionSession>()
    private val deviceConnections = ConcurrentHashMap<String, String>()

    private val _deviceStates = MutableStateFlow<Map<String, DeviceRuntimeState>>(emptyMap())
    val deviceStates: StateFlow<Map<String, DeviceRuntimeState>> = _deviceStates.asStateFlow()

    private val _incomingEvents = MutableSharedFlow<DeviceSignalingEvent>(
        replay = 0,
        extraBufferCapacity = EVENT_BUFFER_CAPACITY,
    )
    val incomingEvents: SharedFlow<DeviceSignalingEvent> = _incomingEvents.asSharedFlow()

    /**
     * Generates and activates a single-use pairing token valid for [ttlMs] milliseconds.
     */
    fun createPairingToken(ttlMs: Long = DEFAULT_PAIRING_TTL_MS): PairingTokenSession {
        require(ttlMs > 0L) { "Pairing token TTL must be positive" }
        val session = PairingTokenSession(
            token = hmacAuthHelper.generateTokenHex(),
            expiresAtEpochMs = clock() + ttlMs,
        )
        synchronized(tokenLock) {
            activePairingToken = session
        }
        return session
    }

    fun getActivePairingToken(): PairingTokenSession? = synchronized(tokenLock) {
        val current = activePairingToken ?: return@synchronized null
        if (clock() > current.expiresAtEpochMs) {
            activePairingToken = null
            null
        } else {
            current
        }
    }

    fun clearPairingToken() {
        synchronized(tokenLock) {
            activePairingToken = null
        }
    }

    /**
     * Registers a newly opened socket connection and produces the initial [SignalingMessage.AuthChallenge].
     */
    fun onConnectionOpened(connectionId: String): SignalingMessage.AuthChallenge {
        val nonce = hmacAuthHelper.generateNonceHex()
        sessions[connectionId] = ConnectionSession(
            connectionId = connectionId,
            nonce = nonce,
        )
        return SignalingMessage.AuthChallenge(nonce = nonce)
    }

    suspend fun onMessageReceived(connectionId: String, rawJson: String): ProtocolHandleResult {
        val session = sessions[connectionId] ?: return ProtocolHandleResult()
        val message = runCatching { SignalingJson.decode(rawJson) }.getOrNull()
            ?: return ProtocolHandleResult()

        return when (message) {
            is SignalingMessage.PairRequest -> handlePairRequest(session, message)
            is SignalingMessage.AuthResponse -> handleAuthResponse(session, message)
            is SignalingMessage.HeartbeatPing -> handleHeartbeatPing(session, message)
            is SignalingMessage.SessionReady -> handleSessionReady(session, message)
            is SignalingMessage.SessionStopped -> handleSessionStopped(session, message)
            is SignalingMessage.SdpOffer -> handleSdpOffer(session, message)
            is SignalingMessage.IceCandidateMsg -> handleAuthenticatedEvent(session, message)
            is SignalingMessage.QualityFeedback -> handleAuthenticatedEvent(session, message)
            else -> ProtocolHandleResult()
        }
    }

    private suspend fun handlePairRequest(
        session: ConnectionSession,
        request: SignalingMessage.PairRequest,
    ): ProtocolHandleResult {
        if (request.deviceId.isBlank() || request.pairingToken.isBlank()) {
            return ProtocolHandleResult(
                replies = listOf(SignalingMessage.PairRejected("Missing deviceId or pairingToken")),
            )
        }

        val now = clock()
        val rejectionReason: String? = synchronized(tokenLock) {
            val active = activePairingToken
            when {
                active == null -> "No active pairing session"
                now > active.expiresAtEpochMs -> {
                    activePairingToken = null
                    "Pairing token expired"
                }
                !hmacAuthHelper.constantTimeEquals(active.token, request.pairingToken) -> {
                    "Invalid pairing token"
                }
                else -> {
                    activePairingToken = null
                    null
                }
            }
        }

        if (rejectionReason != null) {
            return ProtocolHandleResult(
                replies = listOf(SignalingMessage.PairRejected(rejectionReason)),
            )
        }

        val deviceSecret = hmacAuthHelper.generateSecretHex()
        val encryptedSecret = cryptoManager.encrypt(deviceSecret)
        val existing = pairedDeviceStore.getById(request.deviceId)

        pairedDeviceStore.savePairedDevice(
            StoredPairedDevice(
                deviceId = request.deviceId,
                deviceName = request.deviceName.ifBlank { request.model },
                model = request.model,
                encryptedDeviceSecret = encryptedSecret,
                lastScreenWidth = existing?.lastScreenWidth ?: 0,
                lastScreenHeight = existing?.lastScreenHeight ?: 0,
                lastSeenEpochMs = now,
                pairedAtEpochMs = existing?.pairedAtEpochMs ?: now,
            ),
        )

        val staleConnectionId = bindAuthenticatedSession(session, request.deviceId)
        updateDeviceState(request.deviceId) { current ->
            current.copy(
                isOnline = true,
                isSessionReady = false,
                isStreaming = false,
                lastSeenEpochMs = now,
            )
        }

        val admin = pairedDeviceStore.getAdminIdentity()
        return ProtocolHandleResult(
            replies = listOf(
                SignalingMessage.PairAccepted(
                    adminId = admin.adminId,
                    adminName = admin.adminName,
                    deviceSecret = deviceSecret,
                ),
            ),
            staleConnectionIdToClose = staleConnectionId,
        )
    }

    private suspend fun handleAuthResponse(
        session: ConnectionSession,
        response: SignalingMessage.AuthResponse,
    ): ProtocolHandleResult {
        if (response.deviceId.isBlank() || response.hmacHex.isBlank()) {
            return ProtocolHandleResult(
                replies = listOf(SignalingMessage.AuthFailed("Missing device credentials")),
            )
        }

        val stored = pairedDeviceStore.getById(response.deviceId)
            ?: return ProtocolHandleResult(
                replies = listOf(SignalingMessage.AuthFailed("Device is not paired")),
            )

        val deviceSecret = runCatching {
            cryptoManager.decrypt(stored.encryptedDeviceSecret)
        }.getOrNull() ?: return ProtocolHandleResult(
            replies = listOf(SignalingMessage.AuthFailed("Stored device key unavailable")),
        )

        val valid = hmacAuthHelper.verifyAuthHmac(
            deviceSecret = deviceSecret,
            nonce = session.nonce,
            deviceId = response.deviceId,
            receivedHmacHex = response.hmacHex,
        )
        if (!valid) {
            return ProtocolHandleResult(
                replies = listOf(SignalingMessage.AuthFailed("Invalid authentication signature")),
            )
        }

        val now = clock()
        val staleConnectionId = bindAuthenticatedSession(session, response.deviceId)
        pairedDeviceStore.updateLastSeen(response.deviceId, now)

        updateDeviceState(response.deviceId) { current ->
            current.copy(
                isOnline = true,
                screenWidth = if (stored.lastScreenWidth > 0) stored.lastScreenWidth else current.screenWidth,
                screenHeight = if (stored.lastScreenHeight > 0) stored.lastScreenHeight else current.screenHeight,
                lastSeenEpochMs = now,
            )
        }

        val admin = pairedDeviceStore.getAdminIdentity()
        return ProtocolHandleResult(
            replies = listOf(SignalingMessage.AuthOk(adminId = admin.adminId)),
            staleConnectionIdToClose = staleConnectionId,
        )
    }

    private suspend fun handleHeartbeatPing(
        session: ConnectionSession,
        ping: SignalingMessage.HeartbeatPing,
    ): ProtocolHandleResult {
        val deviceId = session.deviceId
        if (session.isAuthenticated && deviceId != null) {
            val now = clock()
            updateDeviceState(deviceId) { it.copy(isOnline = true, lastSeenEpochMs = now) }
            pairedDeviceStore.updateLastSeen(deviceId, now)
        }
        return ProtocolHandleResult(
            replies = listOf(SignalingMessage.HeartbeatPong(tsMs = ping.tsMs)),
        )
    }

    private suspend fun handleSessionReady(
        session: ConnectionSession,
        message: SignalingMessage.SessionReady,
    ): ProtocolHandleResult {
        val deviceId = requireAuthenticatedDeviceId(session)
            ?: return ProtocolHandleResult(
                replies = listOf(SignalingMessage.AuthFailed("Authentication required")),
            )
        val now = clock()
        updateDeviceState(deviceId) {
            it.copy(
                isOnline = true,
                isSessionReady = true,
                isStreaming = false,
                screenWidth = message.screenWidth,
                screenHeight = message.screenHeight,
                lastSeenEpochMs = now,
            )
        }
        pairedDeviceStore.updateScreenResolution(
            deviceId = deviceId,
            screenWidth = message.screenWidth,
            screenHeight = message.screenHeight,
            lastSeenEpochMs = now,
        )
        _incomingEvents.tryEmit(DeviceSignalingEvent(deviceId, message))
        return ProtocolHandleResult()
    }

    private fun handleSessionStopped(
        session: ConnectionSession,
        message: SignalingMessage.SessionStopped,
    ): ProtocolHandleResult {
        val deviceId = requireAuthenticatedDeviceId(session)
            ?: return ProtocolHandleResult(
                replies = listOf(SignalingMessage.AuthFailed("Authentication required")),
            )
        val now = clock()
        updateDeviceState(deviceId) {
            it.copy(
                isOnline = true,
                isSessionReady = false,
                isStreaming = false,
                lastSeenEpochMs = now,
            )
        }
        _incomingEvents.tryEmit(DeviceSignalingEvent(deviceId, message))
        return ProtocolHandleResult()
    }

    private fun handleSdpOffer(
        session: ConnectionSession,
        message: SignalingMessage.SdpOffer,
    ): ProtocolHandleResult {
        val deviceId = requireAuthenticatedDeviceId(session)
            ?: return ProtocolHandleResult(
                replies = listOf(SignalingMessage.AuthFailed("Authentication required")),
            )
        val now = clock()
        updateDeviceState(deviceId) {
            it.copy(
                isOnline = true,
                isSessionReady = true,
                isStreaming = true,
                lastSeenEpochMs = now,
            )
        }
        _incomingEvents.tryEmit(DeviceSignalingEvent(deviceId, message))
        return ProtocolHandleResult()
    }

    private fun handleAuthenticatedEvent(
        session: ConnectionSession,
        message: SignalingMessage,
    ): ProtocolHandleResult {
        val deviceId = requireAuthenticatedDeviceId(session)
            ?: return ProtocolHandleResult(
                replies = listOf(SignalingMessage.AuthFailed("Authentication required")),
            )
        val now = clock()
        updateDeviceState(deviceId) { it.copy(isOnline = true, lastSeenEpochMs = now) }
        _incomingEvents.tryEmit(DeviceSignalingEvent(deviceId, message))
        return ProtocolHandleResult()
    }

    fun onConnectionClosed(connectionId: String) {
        val session = sessions.remove(connectionId) ?: return
        val deviceId = session.deviceId ?: return
        val removedCurrent = deviceConnections.remove(deviceId, connectionId)
        if (removedCurrent) {
            updateDeviceState(deviceId) {
                it.copy(
                    isOnline = false,
                    isSessionReady = false,
                    isStreaming = false,
                )
            }
        }
    }

    fun markStreaming(deviceId: String, isStreaming: Boolean) {
        updateDeviceState(deviceId) { current ->
            current.copy(isStreaming = isStreaming && current.isOnline)
        }
    }

    fun getConnectionIdForDevice(deviceId: String): String? = deviceConnections[deviceId]

    fun onDeviceRevoked(deviceId: String): String? {
        val connectionId = deviceConnections.remove(deviceId)
        connectionId?.let { sessions[it]?.isAuthenticated = false }
        _deviceStates.update { it - deviceId }
        return connectionId
    }

    fun clearAllRuntimeState() {
        sessions.clear()
        deviceConnections.clear()
        _deviceStates.value = emptyMap()
    }

    private fun bindAuthenticatedSession(
        session: ConnectionSession,
        deviceId: String,
    ): String? {
        session.deviceId = deviceId
        session.isAuthenticated = true
        val previous = deviceConnections.put(deviceId, session.connectionId)
        return if (previous != null && previous != session.connectionId) previous else null
    }

    private fun requireAuthenticatedDeviceId(session: ConnectionSession): String? {
        val deviceId = session.deviceId
        return if (session.isAuthenticated && !deviceId.isNullOrBlank()) deviceId else null
    }

    private fun updateDeviceState(
        deviceId: String,
        transform: (DeviceRuntimeState) -> DeviceRuntimeState,
    ) {
        _deviceStates.update { currentMap ->
            val updated = transform(currentMap[deviceId] ?: DeviceRuntimeState())
            currentMap + (deviceId to updated)
        }
    }

    companion object {
        const val DEFAULT_PAIRING_TTL_MS = 5L * 60L * 1000L
        private const val EVENT_BUFFER_CAPACITY = 64
    }
}
