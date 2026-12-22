package com.ctrl.client.feature.local_connection

import kotlinx.coroutines.flow.StateFlow

/**
 * Represents a CodeX Admin server discovered on the local Wi-Fi network via NSD.
 */
data class DiscoveredAdmin(
    val serviceName: String,
    val host: String,
    val port: Int,
    val adminId: String? = null
)

/**
 * Discovers CodeX Admin NSD services on the local network.
 * Implementations must stop discovery immediately once a WebSocket connection succeeds.
 */
interface AdminDiscoverer {
    val discoveredAdmin: StateFlow<DiscoveredAdmin?>
    val isDiscovering: StateFlow<Boolean>

    fun startDiscovery(targetAdminId: String? = null)
    fun stopDiscovery()
}
