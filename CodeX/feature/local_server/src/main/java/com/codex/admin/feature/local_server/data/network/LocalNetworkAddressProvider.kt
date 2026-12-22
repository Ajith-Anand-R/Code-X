package com.codex.admin.feature.local_server.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Discovers the active local LAN IPv4 address (Wi-Fi / Ethernet / Hotspot) without requiring
 * internet connectivity, skipping loopback and link-local addresses.
 */
@Singleton
class LocalNetworkAddressProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun getLocalIpv4Address(): String {
        getActiveTransportIpv4()?.let { return it }
        getInterfaceLanIpv4()?.let { return it }
        return ""
    }

    private fun getActiveTransportIpv4(): String? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        return try {
            val activeNetwork = cm.activeNetwork ?: return null
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return null
            val isLanTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (!isLanTransport) return null

            val linkProperties = cm.getLinkProperties(activeNetwork) ?: return null
            linkProperties.linkAddresses
                .asSequence()
                .map { it.address }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { isUsableLanIpv4(it) }
                ?.hostAddress
        } catch (_: SecurityException) {
            null
        }
    }

    private fun getInterfaceLanIpv4(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }
            .getOrNull()
            .orEmpty()

        val candidates = mutableListOf<Pair<Int, String>>()
        for (iface in interfaces) {
            val isUp = runCatching { iface.isUp && !iface.isLoopback && !iface.isVirtual }.getOrDefault(false)
            if (!isUp) continue

            val name = iface.name.orEmpty().lowercase()
            if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet") || name.startsWith("ccmni")) {
                continue
            }

            val priority = when {
                name.startsWith("wlan") -> 0
                name.startsWith("eth") || name.startsWith("en") -> 1
                name.startsWith("ap") || name.startsWith("swlan") -> 2
                else -> 3
            }

            val addrs = runCatching { iface.inetAddresses.toList() }.getOrNull().orEmpty()
            for (addr in addrs) {
                if (addr is Inet4Address && isUsableLanIpv4(addr)) {
                    val host = addr.hostAddress ?: continue
                    val siteBonus = if (addr.isSiteLocalAddress) 0 else 10
                    candidates.add((priority + siteBonus) to host)
                }
            }
        }
        return candidates.minByOrNull { it.first }?.second
    }

    internal companion object {
        fun isUsableLanIpv4(address: Inet4Address): Boolean {
            return !address.isLoopbackAddress &&
                !address.isLinkLocalAddress &&
                !address.isAnyLocalAddress &&
                !address.isMulticastAddress
        }
    }
}
