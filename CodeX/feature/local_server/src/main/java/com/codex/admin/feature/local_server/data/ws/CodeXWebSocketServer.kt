package com.codex.admin.feature.local_server.data.ws

import com.codex.admin.core.model.SignalingJson
import com.codex.admin.core.model.SignalingMessage
import com.codex.admin.feature.local_server.domain.handler.SignalingProtocolHandler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.DefaultSSLWebSocketServerFactory
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext

/**
 * TLS-encrypted WebSocket server (WSS) powered by Java-WebSocket 1.6.0.
 *
 * Binds to [DEFAULT_PORT] (8443) or an ephemeral fallback port (`0`), enforces TLS via
 * [DefaultSSLWebSocketServerFactory], and delegates all pairing, HMAC auth, and WebRTC
 * signaling messages to [SignalingProtocolHandler].
 */
class CodeXWebSocketServer(
    requestedPort: Int,
    sslContext: SSLContext,
    private val protocolHandler: SignalingProtocolHandler,
    private val scope: CoroutineScope,
    private val onUnexpectedStop: ((Throwable?) -> Unit)? = null,
) : WebSocketServer(InetSocketAddress(requestedPort)) {

    private val startDeferred = CompletableDeferred<Int>()
    private val connections = ConcurrentHashMap<String, WebSocket>()
    private val connectionMutexes = ConcurrentHashMap<String, Mutex>()

    init {
        isReuseAddr = true
        connectionLostTimeout = CONNECTION_LOST_TIMEOUT_SEC
        setWebSocketFactory(DefaultSSLWebSocketServerFactory(sslContext))
    }

    suspend fun awaitStart(): Int {
        start()
        return startDeferred.await()
    }

    override fun onStart() {
        if (!startDeferred.isCompleted) {
            startDeferred.complete(port)
        }
    }

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        val connectionId = UUID.randomUUID().toString()
        conn.setAttachment(connectionId)
        connections[connectionId] = conn
        connectionMutexes[connectionId] = Mutex()

        val challenge = protocolHandler.onConnectionOpened(connectionId)
        sendRaw(conn, challenge)
    }

    override fun onMessage(conn: WebSocket, message: String) {
        val connectionId = conn.getAttachment<String>() ?: return
        val mutex = connectionMutexes[connectionId] ?: Mutex()
        scope.launch {
            mutex.withLock {
                val result = protocolHandler.onMessageReceived(connectionId, message)
                result.staleConnectionIdToClose?.let { staleId ->
                    connections.remove(staleId)?.let { staleSocket ->
                        runCatching { staleSocket.close(CLOSE_SUPERSEDED, "Replaced by new session") }
                    }
                    connectionMutexes.remove(staleId)
                }
                result.replies.forEach { reply ->
                    sendRaw(conn, reply)
                }
            }
        }
    }

    override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
        val connectionId = conn.getAttachment<String>() ?: return
        connections.remove(connectionId)
        connectionMutexes.remove(connectionId)
        protocolHandler.onConnectionClosed(connectionId)
    }

    override fun onError(conn: WebSocket?, ex: Exception) {
        if (conn == null) {
            if (!startDeferred.isCompleted) {
                startDeferred.completeExceptionally(ex)
            } else {
                onUnexpectedStop?.invoke(ex)
            }
        }
    }

    fun sendToDevice(deviceId: String, message: SignalingMessage): Boolean {
        val connectionId = protocolHandler.getConnectionIdForDevice(deviceId) ?: return false
        val conn = connections[connectionId] ?: return false
        return sendRaw(conn, message)
    }

    fun closeConnectionById(
        connectionId: String,
        code: Int = CLOSE_NORMAL,
        reason: String = "Disconnected",
    ) {
        connectionMutexes.remove(connectionId)
        val conn = connections.remove(connectionId) ?: return
        runCatching {
            if (conn.isOpen) {
                conn.close(code, reason)
            }
        }
    }

    fun stopGracefully() {
        runCatching { stop(STOP_TIMEOUT_MS) }
        connections.clear()
        connectionMutexes.clear()
    }

    private fun sendRaw(conn: WebSocket, message: SignalingMessage): Boolean {
        if (!conn.isOpen) return false
        return runCatching {
            conn.send(SignalingJson.encode(message))
            true
        }.getOrDefault(false)
    }

    companion object {
        const val DEFAULT_PORT = 8443
        private const val CONNECTION_LOST_TIMEOUT_SEC = 30
        private const val STOP_TIMEOUT_MS = 1_000
        private const val CLOSE_NORMAL = 1000
        private const val CLOSE_SUPERSEDED = 4001
    }
}
