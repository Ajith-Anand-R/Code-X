package com.ctrl.client.feature.local_connection

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Discovers CodeX Admin instances advertising "_codex-ctrl._tcp." over local Wi-Fi
 * using Android's [NsdManager], resolves host IP and port, and stops discovery
 * immediately when [stopDiscovery] is called (e.g. once WebSocket connects).
 */
@Singleton
class NsdAdminDiscoverer @Inject constructor(
    @ApplicationContext private val context: Context
) : AdminDiscoverer {

    private val nsdManager: NsdManager? by lazy {
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }

    private val wifiManager: WifiManager? by lazy {
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }

    private val lock = Any()
    private val pendingResolveQueue = ArrayDeque<NsdServiceInfo>()
    private var isResolving = false
    private var activeListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var targetAdminIdFilter: String? = null

    private val _discoveredAdmin = MutableStateFlow<DiscoveredAdmin?>(null)
    override val discoveredAdmin: StateFlow<DiscoveredAdmin?> = _discoveredAdmin.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    override val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    override fun startDiscovery(targetAdminId: String?) {
        val manager = nsdManager ?: return
        synchronized(lock) {
            if (activeListener != null) {
                targetAdminIdFilter = targetAdminId
                return
            }
            targetAdminIdFilter = targetAdminId
            _discoveredAdmin.value = null
            pendingResolveQueue.clear()
            isResolving = false

            acquireMulticastLockLocked()

            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    _isDiscovering.value = true
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (!serviceInfo.serviceType.contains(SERVICE_TYPE_PREFIX)) return
                    enqueueResolve(serviceInfo)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    val current = _discoveredAdmin.value
                    if (current != null && current.serviceName == serviceInfo.serviceName) {
                        _discoveredAdmin.value = null
                    }
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    _isDiscovering.value = false
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    stopDiscovery()
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    synchronized(lock) {
                        activeListener = null
                        releaseMulticastLockLocked()
                    }
                    _isDiscovering.value = false
                }
            }

            activeListener = listener
            runCatching {
                manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            }.onFailure {
                activeListener = null
                releaseMulticastLockLocked()
                _isDiscovering.value = false
            }
        }
    }

    override fun stopDiscovery() {
        val manager = nsdManager
        synchronized(lock) {
            pendingResolveQueue.clear()
            isResolving = false
            val listener = activeListener
            activeListener = null
            if (listener != null && manager != null) {
                runCatching { manager.stopServiceDiscovery(listener) }
            }
            releaseMulticastLockLocked()
            _isDiscovering.value = false
        }
    }

    private fun enqueueResolve(serviceInfo: NsdServiceInfo) {
        synchronized(lock) {
            if (activeListener == null) return
            pendingResolveQueue.addLast(serviceInfo)
            if (!isResolving) {
                resolveNextLocked()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNextLocked() {
        val manager = nsdManager
        if (activeListener == null || manager == null) {
            pendingResolveQueue.clear()
            isResolving = false
            return
        }
        val next = pendingResolveQueue.removeFirstOrNull()
        if (next == null) {
            isResolving = false
            return
        }
        isResolving = true
        runCatching {
            manager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(lock) {
                        resolveNextLocked()
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    handleResolvedService(serviceInfo)
                    synchronized(lock) {
                        resolveNextLocked()
                    }
                }
            })
        }.onFailure {
            isResolving = false
            resolveNextLocked()
        }
    }

    @Suppress("DEPRECATION")
    private fun handleResolvedService(serviceInfo: NsdServiceInfo) {
        val hostAddress = extractPreferredHost(serviceInfo) ?: return
        val attrAdminId = serviceInfo.attributes?.get(ATTR_ADMIN_ID)?.decodeToString()
        val attrPort = serviceInfo.attributes?.get(ATTR_PORT)?.decodeToString()?.toIntOrNull()
        val resolvedPort = attrPort ?: serviceInfo.port
        if (resolvedPort <= 0) return

        val filter = synchronized(lock) { targetAdminIdFilter }
        if (filter != null && attrAdminId != null && attrAdminId != filter) {
            return
        }

        _discoveredAdmin.value = DiscoveredAdmin(
            serviceName = serviceInfo.serviceName,
            host = hostAddress,
            port = resolvedPort,
            adminId = attrAdminId
        )
    }

    @Suppress("DEPRECATION")
    private fun extractPreferredHost(serviceInfo: NsdServiceInfo): String? {
        val candidates = buildList<InetAddress> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                addAll(serviceInfo.hostAddresses)
            }
            serviceInfo.host?.let { add(it) }
        }
        val preferred = candidates.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?: candidates.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?: candidates.firstOrNull()
        return preferred?.hostAddress?.substringBefore('%')
    }

    private fun acquireMulticastLockLocked() {
        runCatching {
            val lockInstance = multicastLock ?: wifiManager
                ?.createMulticastLock("ctrl_nsd_lock")
                ?.apply { setReferenceCounted(false) }
                ?.also { multicastLock = it }
            if (lockInstance != null && !lockInstance.isHeld) {
                lockInstance.acquire()
            }
        }
    }

    private fun releaseMulticastLockLocked() {
        runCatching {
            multicastLock?.let {
                if (it.isHeld) it.release()
            }
        }
    }

    companion object {
        const val SERVICE_TYPE = "_codex-ctrl._tcp."
        private const val SERVICE_TYPE_PREFIX = "_codex-ctrl._tcp"
        private const val ATTR_ADMIN_ID = "adminId"
        private const val ATTR_PORT = "port"
    }
}
