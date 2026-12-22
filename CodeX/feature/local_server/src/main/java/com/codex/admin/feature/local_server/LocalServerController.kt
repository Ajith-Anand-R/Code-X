package com.codex.admin.feature.local_server

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.codex.admin.core.database.PairedDeviceDao
import com.codex.admin.core.database.toDomain
import com.codex.admin.core.model.ActiveSession
import com.codex.admin.core.model.PairedDevice
import com.codex.admin.core.model.QrPairingPayload
import com.codex.admin.core.model.ServerStatus
import com.codex.admin.core.model.SignalingMessage
import com.codex.admin.core.model.StreamConfig
import com.codex.admin.core.model.StreamQualityMetrics
import com.codex.admin.core.security.LocalTlsCertificateManager
import com.codex.admin.feature.local_server.data.network.LocalNetworkAddressProvider
import com.codex.admin.feature.local_server.data.nsd.NsdAdvertiser
import com.codex.admin.feature.local_server.data.ws.CodeXWebSocketServer
import com.codex.admin.feature.local_server.domain.handler.SignalingProtocolHandler
import com.codex.admin.feature.local_server.domain.model.DeviceSignalingEvent
import com.codex.admin.feature.local_server.domain.model.PairingTokenSession
import com.codex.admin.feature.local_server.domain.repository.PairedDeviceStore
import com.codex.admin.feature.local_server.service.SignalingServerService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single source of truth for the local CodeX WSS signaling server, NSD advertiser,
 * paired device runtime presence, and active screen-viewing sessions.
 */
@Singleton
class LocalServerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tlsCertificateManager: LocalTlsCertificateManager,
    private val networkAddressProvider: LocalNetworkAddressProvider,
    private val nsdAdvertiser: NsdAdvertiser,
    private val pairedDeviceDao: PairedDeviceDao,
    private val pairedDeviceStore: PairedDeviceStore,
    private val protocolHandler: SignalingProtocolHandler,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverMutex = Mutex()

    @Volatile
    private var webSocketServer: CodeXWebSocketServer? = null

    private val _serverStatus = MutableStateFlow(ServerStatus())
    val serverStatus: StateFlow<ServerStatus> = _serverStatus.asStateFlow()

    private val _activeSessions = MutableStateFlow<List<ActiveSession>>(emptyList())
    val activeSessions: StateFlow<List<ActiveSession>> = _activeSessions.asStateFlow()

    val incomingEvents: SharedFlow<DeviceSignalingEvent> = protocolHandler.incomingEvents

    val pairedDevices: StateFlow<List<PairedDevice>> = combine(
        pairedDeviceDao.observeAll(),
        protocolHandler.deviceStates,
    ) { entities, runtimeStates ->
        entities.map { entity ->
            val runtime = runtimeStates[entity.deviceId]
            val base = entity.toDomain(
                isOnline = runtime?.isOnline == true,
                isSessionReady = runtime?.isSessionReady == true,
                isStreaming = runtime?.isStreaming == true,
            )
            if (runtime != null) {
                base.copy(
                    screenWidth = if (runtime.screenWidth > 0) runtime.screenWidth else base.screenWidth,
                    screenHeight = if (runtime.screenHeight > 0) runtime.screenHeight else base.screenHeight,
                    lastSeenEpochMs = maxOf(base.lastSeenEpochMs, runtime.lastSeenEpochMs),
                )
            } else {
                base
            }
        }
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList(),
    )

    init {
        scope.launch {
            nsdAdvertiser.registeredServiceName.collect { registeredName ->
                if (registeredName.isNotBlank()) {
                    _serverStatus.update { current ->
                        if (current.isRunning) current.copy(serviceName = registeredName) else current
                    }
                }
            }
        }
    }

    /**
     * Starts the foreground [SignalingServerService], which brings up WSS and NSD advertising.
     */
    fun startServer() {
        val intent = Intent(context, SignalingServerService::class.java).apply {
            action = SignalingServerService.ACTION_START
        }
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }.onFailure {
            scope.launch { ensureStarted() }
        }
    }

    /**
     * Stops the foreground service, WSS server, and NSD advertising cleanly.
     */
    fun stopServer() {
        val intent = Intent(context, SignalingServerService::class.java).apply {
            action = SignalingServerService.ACTION_STOP
        }
        runCatching { context.startService(intent) }
        scope.launch { stopInternal() }
    }

    internal fun startInternalAsync() {
        scope.launch { ensureStarted() }
    }

    internal fun stopInternalAsync() {
        scope.launch { stopInternal() }
    }

    suspend fun ensureStarted(): ServerStatus = serverMutex.withLock {
        val existing = webSocketServer
        if (existing != null && _serverStatus.value.isRunning) {
            val refreshedIp = networkAddressProvider.getLocalIpv4Address()
            if (refreshedIp.isNotBlank() && refreshedIp != _serverStatus.value.hostIp) {
                _serverStatus.update { it.copy(hostIp = refreshedIp) }
            }
            return@withLock _serverStatus.value
        }

        val sslContext = tlsCertificateManager.getSslContext()
        val certFingerprint = tlsCertificateManager.getCertFingerprint()
        val admin = pairedDeviceStore.getAdminIdentity()
        val serviceName = buildServiceName(admin.adminId)

        val (server, boundPort) = startWithEphemeralFallback(sslContext)
        webSocketServer = server

        val hostIp = networkAddressProvider.getLocalIpv4Address()
        nsdAdvertiser.start(
            serviceName = serviceName,
            port = boundPort,
            adminId = admin.adminId,
        )

        val status = ServerStatus(
            isRunning = true,
            hostIp = hostIp,
            port = boundPort,
            serviceName = serviceName,
            certFingerprint = certFingerprint,
        )
        _serverStatus.value = status
        status
    }

    private suspend fun stopInternal() = serverMutex.withLock {
        nsdAdvertiser.stop()
        webSocketServer?.stopGracefully()
        webSocketServer = null
        protocolHandler.clearAllRuntimeState()
        _activeSessions.value = emptyList()
        _serverStatus.update {
            it.copy(isRunning = false)
        }
    }

    fun refreshNetworkAddress() {
        val ip = networkAddressProvider.getLocalIpv4Address()
        if (ip.isNotBlank()) {
            _serverStatus.update { it.copy(hostIp = ip) }
        }
    }

    fun createPairingToken(
        ttlMs: Long = SignalingProtocolHandler.DEFAULT_PAIRING_TTL_MS,
    ): PairingTokenSession = protocolHandler.createPairingToken(ttlMs)

    /**
     * Ensures the local WSS server is running and creates a single-use [QrPairingPayload]
     * with a 5-minute default expiration window.
     */
    suspend fun createQrPairingPayload(
        ttlMs: Long = SignalingProtocolHandler.DEFAULT_PAIRING_TTL_MS,
    ): QrPairingPayload {
        startServer()
        val status = ensureStarted()
        val admin = pairedDeviceStore.getAdminIdentity()
        val tokenSession = protocolHandler.createPairingToken(ttlMs)
        val hostIp = status.hostIp.ifBlank { networkAddressProvider.getLocalIpv4Address() }

        return QrPairingPayload(
            adminId = admin.adminId,
            adminName = admin.adminName,
            host = hostIp,
            port = status.port,
            serviceName = status.serviceName.ifBlank { buildServiceName(admin.adminId) },
            certFingerprint = status.certFingerprint.ifBlank { tlsCertificateManager.getCertFingerprint() },
            pairingToken = tokenSession.token,
            expiresAtEpochMs = tokenSession.expiresAtEpochMs,
        )
    }

    fun sendStartStream(
        deviceId: String,
        config: StreamConfig = StreamConfig(),
    ): Boolean {
        val message = SignalingMessage.StartStream(
            maxWidth = config.maxWidth,
            maxHeight = config.maxHeight,
            targetFps = config.targetFps,
            maxBitrateKbps = config.maxBitrateKbps,
        )
        val sent = webSocketServer?.sendToDevice(deviceId, message) == true
        if (sent) {
            protocolHandler.markStreaming(deviceId, isStreaming = true)
        }
        return sent
    }

    fun sendStopStream(
        deviceId: String,
        reason: String = "Admin stopped viewing",
    ): Boolean {
        protocolHandler.markStreaming(deviceId, isStreaming = false)
        unregisterViewingSession(deviceId)
        return webSocketServer?.sendToDevice(
            deviceId = deviceId,
            message = SignalingMessage.StopStream(reason = reason),
        ) == true
    }

    fun sendSdpAnswer(deviceId: String, sdp: String): Boolean =
        webSocketServer?.sendToDevice(
            deviceId = deviceId,
            message = SignalingMessage.SdpAnswer(sdp = sdp),
        ) == true

    fun sendIceCandidate(
        deviceId: String,
        sdpMid: String,
        sdpMLineIndex: Int,
        candidate: String,
    ): Boolean = webSocketServer?.sendToDevice(
        deviceId = deviceId,
        message = SignalingMessage.IceCandidateMsg(
            sdpMid = sdpMid,
            sdpMLineIndex = sdpMLineIndex,
            candidate = candidate,
        ),
    ) == true

    fun sendQualityFeedback(
        deviceId: String,
        rttMs: Long,
        packetLossPercent: Float,
    ): Boolean = webSocketServer?.sendToDevice(
        deviceId = deviceId,
        message = SignalingMessage.QualityFeedback(
            rttMs = rttMs,
            packetLossPercent = packetLossPercent,
        ),
    ) == true

    fun revokeDevice(
        deviceId: String,
        reason: String = "Unpaired by admin",
    ): Boolean {
        val sent = webSocketServer?.sendToDevice(
            deviceId = deviceId,
            message = SignalingMessage.DeviceUnpaired(reason = reason),
        ) == true
        val connectionId = protocolHandler.onDeviceRevoked(deviceId)
        if (connectionId != null) {
            webSocketServer?.closeConnectionById(
                connectionId = connectionId,
                code = CLOSE_DEVICE_UNPAIRED,
                reason = reason,
            )
        }
        unregisterViewingSession(deviceId)
        return sent
    }

    fun registerViewingSession(deviceId: String, deviceName: String) {
        val now = System.currentTimeMillis()
        _activeSessions.update { sessions ->
            val filtered = sessions.filterNot { it.deviceId == deviceId }
            filtered + ActiveSession(
                deviceId = deviceId,
                deviceName = deviceName,
                startedAtEpochMs = now,
            )
        }
    }

    fun updateSessionMetrics(deviceId: String, metrics: StreamQualityMetrics) {
        _activeSessions.update { sessions ->
            sessions.map { session ->
                if (session.deviceId == deviceId) session.copy(metrics = metrics) else session
            }
        }
    }

    fun unregisterViewingSession(deviceId: String) {
        _activeSessions.update { sessions ->
            sessions.filterNot { it.deviceId == deviceId }
        }
    }

    private suspend fun startWithEphemeralFallback(
        sslContext: javax.net.ssl.SSLContext,
    ): Pair<CodeXWebSocketServer, Int> {
        val primary = createWebSocketServer(CodeXWebSocketServer.DEFAULT_PORT, sslContext)
        return try {
            val port = primary.awaitStart()
            primary to port
        } catch (_: Exception) {
            primary.stopGracefully()
            val fallback = createWebSocketServer(EPHEMERAL_PORT, sslContext)
            val port = fallback.awaitStart()
            fallback to port
        }
    }

    private fun createWebSocketServer(
        port: Int,
        sslContext: javax.net.ssl.SSLContext,
    ): CodeXWebSocketServer = CodeXWebSocketServer(
        requestedPort = port,
        sslContext = sslContext,
        protocolHandler = protocolHandler,
        scope = scope,
        onUnexpectedStop = {
            scope.launch { stopInternal() }
        },
    )

    private fun buildServiceName(adminId: String): String {
        val suffix = adminId.replace("-", "").take(6).ifBlank { "admin" }
        return "$SERVICE_NAME_PREFIX$suffix"
    }

    companion object {
        private const val EPHEMERAL_PORT = 0
        private const val SERVICE_NAME_PREFIX = "CodeX-"
        private const val CLOSE_DEVICE_UNPAIRED = 4000
    }
}
