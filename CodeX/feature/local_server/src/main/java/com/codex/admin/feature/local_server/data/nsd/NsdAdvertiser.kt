package com.codex.admin.feature.local_server.data.nsd

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Advertises the CodeX WSS control endpoint on the local network using Android NsdManager
 * (`_codex-ctrl._tcp.`) with `adminId` and `port` TXT attributes.
 */
@Singleton
class NsdAdvertiser @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val nsdManager: NsdManager? by lazy {
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }

    private val lock = Any()
    private var activeListener: NsdManager.RegistrationListener? = null

    private val _registeredServiceName = MutableStateFlow("")
    val registeredServiceName: StateFlow<String> = _registeredServiceName.asStateFlow()

    private val _isRegistered = MutableStateFlow(false)
    val isRegistered: StateFlow<Boolean> = _isRegistered.asStateFlow()

    fun start(serviceName: String, port: Int, adminId: String) {
        val manager = nsdManager ?: return
        synchronized(lock) {
            stopLocked(manager)

            val serviceInfo = NsdServiceInfo().apply {
                this.serviceName = serviceName
                this.serviceType = SERVICE_TYPE
                this.port = port
                setAttribute(ATTR_ADMIN_ID, adminId)
                setAttribute(ATTR_PORT, port.toString())
            }

            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(registeredInfo: NsdServiceInfo) {
                    _registeredServiceName.value = registeredInfo.serviceName.orEmpty()
                    _isRegistered.value = true
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    _isRegistered.value = false
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                    _isRegistered.value = false
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    _isRegistered.value = false
                }
            }

            activeListener = listener
            _registeredServiceName.value = serviceName
            runCatching {
                manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
            }.onFailure {
                activeListener = null
                _isRegistered.value = false
            }
        }
    }

    fun stop() {
        val manager = nsdManager ?: return
        synchronized(lock) {
            stopLocked(manager)
        }
    }

    private fun stopLocked(manager: NsdManager) {
        val listener = activeListener ?: return
        activeListener = null
        _isRegistered.value = false
        runCatching {
            manager.unregisterService(listener)
        }
    }

    companion object {
        const val SERVICE_TYPE = "_codex-ctrl._tcp."
        private const val ATTR_ADMIN_ID = "adminId"
        private const val ATTR_PORT = "port"
    }
}
