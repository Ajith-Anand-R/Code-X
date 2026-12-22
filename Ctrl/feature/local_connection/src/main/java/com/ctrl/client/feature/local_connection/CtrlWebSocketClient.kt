package com.ctrl.client.feature.local_connection

import com.ctrl.client.core.model.ClientConnectionState
import com.ctrl.client.core.model.QrPairingPayload
import com.ctrl.client.core.model.SignalingMessage
import com.ctrl.client.core.security.HmacSigner
import com.ctrl.client.core.security.PinnedTlsSocketFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Pure exponential backoff calculator (2s..30s) for WSS reconnect scheduling.
 */
object ReconnectBackoff {
    const val INITIAL_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 30_000L

    fun delayMsForAttempt(attempt: Int): Long {
        if (attempt <= 0) return INITIAL_DELAY_MS
        val shift = min(attempt, 4)
        return min(INITIAL_DELAY_MS shl shift, MAX_DELAY_MS)
    }
}

/**
 * Pinned-TLS OkHttp WebSocket client for Ctrl <-> CodeX local signaling.
 *
 * - Pins the server SHA-256 certificate fingerprint via [PinnedTlsSocketFactory].
 * - Uses 30s WebSocket PING frames (`pingInterval`) for liveness with zero busy polling.
 * - Immediately stops [AdminDiscoverer] once authenticated (`AuthOk`).
 * - Reconnects with exponential backoff (2s..30s) when paired and not manually disconnected,
 *   using NSD discovery to resolve updated LAN host/port if the saved host is unreachable.
 */
@Singleton
class CtrlWebSocketClient @Inject constructor(
    private val baseOkHttpClient: OkHttpClient,
    private val pinnedTlsSocketFactory: PinnedTlsSocketFactory,
    private val hmacSigner: HmacSigner,
    private val adminDiscoverer: AdminDiscoverer,
) : CtrlSignalingClient {

    private data class SessionTarget(
        val host: String,
        val port: Int,
        val certFingerprint: String,
        val deviceId: String,
        val deviceName: String,
        val deviceSecret: String,
        val adminId: String,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val socketLock = Any()
    private val generationCounter = AtomicLong(0L)

    private var activeWebSocket: WebSocket? = null
    private var currentTarget: SessionTarget? = null
    private var reconnectJob: Job? = null
    private var nsdObserverJob: Job? = null
    private var manuallyDisconnected = false
    private var reconnectAttempt = 0

    private val _connectionState = MutableStateFlow<ClientConnectionState>(ClientConnectionState.Disconnected)
    override val connectionState: StateFlow<ClientConnectionState> = _connectionState.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<SignalingMessage>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val incomingMessages: SharedFlow<SignalingMessage> = _incomingMessages.asSharedFlow()

    private val _activeEndpoint = MutableStateFlow<Pair<String, Int>?>(null)
    override val activeEndpoint: StateFlow<Pair<String, Int>?> = _activeEndpoint.asStateFlow()

    override suspend fun pairWithAdmin(
        payload: QrPairingPayload,
        deviceId: String,
        deviceName: String,
        model: String,
    ): Result<SignalingMessage.PairAccepted> {
        val resultDeferred = CompletableDeferred<Result<SignalingMessage.PairAccepted>>()

        val client = runCatching { buildPinnedClient(payload.certFingerprint) }
            .getOrElse { return Result.failure(it) }

        val request = Request.Builder()
            .url("wss://${payload.host}:${payload.port}")
            .build()

        val pairingSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val req = SignalingMessage.PairRequest(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    model = model,
                    pairingToken = payload.pairingToken
                )
                webSocket.send(SignalingMessage.encode(req))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = runCatching { SignalingMessage.decode(text) }.getOrNull() ?: return
                when (message) {
                    is SignalingMessage.PairAccepted -> {
                        resultDeferred.complete(Result.success(message))
                        webSocket.close(NORMAL_CLOSE_CODE, "Pairing completed")
                    }
                    is SignalingMessage.PairRejected -> {
                        resultDeferred.complete(
                            Result.failure(IllegalStateException(message.reason.ifBlank { "Pairing rejected by admin" }))
                        )
                        webSocket.close(NORMAL_CLOSE_CODE, "Pairing rejected")
                    }
                    else -> Unit
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!resultDeferred.isCompleted) {
                    resultDeferred.complete(Result.failure(t))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!resultDeferred.isCompleted) {
                    resultDeferred.complete(
                        Result.failure(IllegalStateException("Connection closed during pairing: $reason"))
                    )
                }
            }
        })

        val outcome = withTimeoutOrNull(PAIRING_TIMEOUT_MS) {
            resultDeferred.await()
        }
        if (outcome == null) {
            pairingSocket.cancel()
            return Result.failure(IllegalStateException("Pairing timed out. Ensure both devices are on the same Wi-Fi."))
        }
        return outcome
    }

    override fun connect(
        host: String,
        port: Int,
        certFingerprint: String,
        deviceId: String,
        deviceName: String,
        deviceSecret: String,
        adminId: String,
    ) {
        val target = SessionTarget(
            host = host,
            port = port,
            certFingerprint = certFingerprint,
            deviceId = deviceId,
            deviceName = deviceName,
            deviceSecret = deviceSecret,
            adminId = adminId
        )
        synchronized(socketLock) {
            currentTarget = target
            manuallyDisconnected = false
            reconnectAttempt = 0
            reconnectJob?.cancel()
            reconnectJob = null
        }
        openSessionSocket(target)
    }

    override fun disconnect(clearSession: Boolean) {
        synchronized(socketLock) {
            manuallyDisconnected = true
            generationCounter.incrementAndGet()
            reconnectJob?.cancel()
            reconnectJob = null
            nsdObserverJob?.cancel()
            nsdObserverJob = null
            if (clearSession) {
                currentTarget = null
            }
            activeWebSocket?.close(NORMAL_CLOSE_CODE, "Client disconnected")
            activeWebSocket = null
        }
        adminDiscoverer.stopDiscovery()
        _activeEndpoint.value = null
        _connectionState.value = ClientConnectionState.Disconnected
    }

    override fun send(message: SignalingMessage): Boolean {
        val socket = synchronized(socketLock) { activeWebSocket } ?: return false
        return socket.send(SignalingMessage.encode(message))
    }

    private fun openSessionSocket(target: SessionTarget) {
        val generation = generationCounter.incrementAndGet()
        synchronized(socketLock) {
            activeWebSocket?.cancel()
            activeWebSocket = null
        }

        _connectionState.value = ClientConnectionState.Connecting

        val client = runCatching { buildPinnedClient(target.certFingerprint) }
            .getOrElse { error ->
                _connectionState.value = ClientConnectionState.Error(error.message ?: "TLS configuration error")
                return
            }

        val request = Request.Builder()
            .url("wss://${target.host}:${target.port}")
            .build()

        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (generation != generationCounter.get()) {
                    webSocket.close(NORMAL_CLOSE_CODE, "Superseded")
                    return
                }
                _connectionState.value = ClientConnectionState.Authenticating
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (generation != generationCounter.get()) return
                val message = runCatching { SignalingMessage.decode(text) }.getOrNull() ?: return
                handleIncomingMessage(webSocket, target, generation, message)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL_CLOSE_CODE, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleSocketDisconnected(generation, reason.ifBlank { "Connection closed" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                handleSocketDisconnected(generation, t.message ?: "Connection lost")
            }
        })

        synchronized(socketLock) {
            if (generation == generationCounter.get() && !manuallyDisconnected) {
                activeWebSocket = socket
            } else {
                socket.cancel()
            }
        }
    }

    internal fun handleIncomingMessage(
        webSocket: WebSocket,
        deviceId: String,
        deviceName: String,
        deviceSecret: String,
        message: SignalingMessage
    ) {
        when (message) {
            is SignalingMessage.AuthChallenge -> {
                _connectionState.value = ClientConnectionState.Authenticating
                val hmacHex = hmacSigner.signAuthChallenge(
                    deviceSecret = deviceSecret,
                    nonce = message.nonce,
                    deviceId = deviceId
                )
                webSocket.send(
                    SignalingMessage.encode(
                        SignalingMessage.AuthResponse(
                            deviceId = deviceId,
                            deviceName = deviceName,
                            hmacHex = hmacHex
                        )
                    )
                )
            }

            is SignalingMessage.AuthOk -> {
                synchronized(socketLock) {
                    reconnectAttempt = 0
                    reconnectJob?.cancel()
                    reconnectJob = null
                    nsdObserverJob?.cancel()
                    nsdObserverJob = null
                }
                // Stop NSD immediately once WebSocket connects & authenticates (zero idle battery/network waste)
                adminDiscoverer.stopDiscovery()
                _connectionState.value = ClientConnectionState.Connected
            }

            is SignalingMessage.AuthFailed -> {
                synchronized(socketLock) {
                    manuallyDisconnected = true
                    activeWebSocket = null
                }
                adminDiscoverer.stopDiscovery()
                webSocket.close(NORMAL_CLOSE_CODE, "Auth failed")
                _connectionState.value = ClientConnectionState.Error(
                    message.reason.ifBlank { "Authentication failed" }
                )
            }

            is SignalingMessage.DeviceUnpaired -> {
                synchronized(socketLock) {
                    manuallyDisconnected = true
                    currentTarget = null
                    activeWebSocket = null
                }
                adminDiscoverer.stopDiscovery()
                _activeEndpoint.value = null
                _connectionState.value = ClientConnectionState.Disconnected
                _incomingMessages.tryEmit(message)
                webSocket.close(NORMAL_CLOSE_CODE, "Device unpaired")
            }

            is SignalingMessage.HeartbeatPing -> {
                webSocket.send(SignalingMessage.encode(SignalingMessage.HeartbeatPong(message.tsMs)))
            }

            else -> {
                _incomingMessages.tryEmit(message)
            }
        }
    }

    private fun handleIncomingMessage(
        webSocket: WebSocket,
        target: SessionTarget,
        generation: Long,
        message: SignalingMessage
    ) {
        if (generation != generationCounter.get()) return
        if (message is SignalingMessage.AuthOk) {
            _activeEndpoint.value = target.host to target.port
        }
        handleIncomingMessage(
            webSocket = webSocket,
            deviceId = target.deviceId,
            deviceName = target.deviceName,
            deviceSecret = target.deviceSecret,
            message = message
        )
    }

    private fun handleSocketDisconnected(generation: Long, reason: String) {
        val targetToReconnect: SessionTarget?
        val delayMs: Long
        synchronized(socketLock) {
            if (generation != generationCounter.get()) return
            activeWebSocket = null
            _activeEndpoint.value = null
            if (manuallyDisconnected || currentTarget == null) {
                _connectionState.value = ClientConnectionState.Disconnected
                return
            }
            targetToReconnect = currentTarget
            delayMs = ReconnectBackoff.delayMsForAttempt(reconnectAttempt)
            reconnectAttempt += 1
        }

        _connectionState.value = ClientConnectionState.Error(reason)
        scheduleReconnect(targetToReconnect!!, delayMs)
    }

    private fun scheduleReconnect(target: SessionTarget, delayMs: Long) {
        synchronized(socketLock) {
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(delayMs)
                val latestTarget = synchronized(socketLock) {
                    if (manuallyDisconnected) return@launch
                    currentTarget
                } ?: return@launch

                // Start NSD discovery during reconnect so DHCP IP changes are resolved automatically.
                startNsdFallbackIfNeeded(latestTarget.adminId)
                openSessionSocket(latestTarget)
            }
        }
    }

    private fun startNsdFallbackIfNeeded(adminId: String) {
        adminDiscoverer.startDiscovery(targetAdminId = adminId)
        synchronized(socketLock) {
            if (nsdObserverJob?.isActive == true) return
            nsdObserverJob = scope.launch {
                adminDiscoverer.discoveredAdmin.collectLatest { discovered ->
                    if (discovered == null) return@collectLatest
                    val updatedTarget: SessionTarget?
                    synchronized(socketLock) {
                        val current = currentTarget ?: return@collectLatest
                        if (manuallyDisconnected) return@collectLatest
                        if (current.host == discovered.host && current.port == discovered.port) {
                            return@collectLatest
                        }
                        updatedTarget = current.copy(host = discovered.host, port = discovered.port)
                        currentTarget = updatedTarget
                    }
                    if (updatedTarget != null && _connectionState.value !is ClientConnectionState.Connected) {
                        openSessionSocket(updatedTarget)
                    }
                }
            }
        }
    }

    private fun buildPinnedClient(certFingerprint: String): OkHttpClient {
        val tlsConfig = pinnedTlsSocketFactory.create(certFingerprint)
        return baseOkHttpClient.newBuilder()
            .sslSocketFactory(tlsConfig.sslSocketFactory, tlsConfig.trustManager)
            .hostnameVerifier(tlsConfig.hostnameVerifier)
            .pingInterval(WS_PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    companion object {
        private const val WS_PING_INTERVAL_SECONDS = 30L
        private const val CONNECT_TIMEOUT_SECONDS = 10L
        private const val PAIRING_TIMEOUT_MS = 15_000L
        private const val NORMAL_CLOSE_CODE = 1000
    }
}
