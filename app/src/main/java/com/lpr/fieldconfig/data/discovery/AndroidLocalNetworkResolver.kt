package com.lpr.fieldconfig.data.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address

/** Reads the active Wi-Fi/Ethernet IPv4 link; cellular and VPN-only links are rejected. */
class AndroidLocalNetworkResolver(private val context: Context) : LocalNetworkResolver {
    override fun current(): Ipv4Network? {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val network = manager.activeNetwork ?: return null
        val capabilities = manager.getNetworkCapabilities(network) ?: return null
        val usableTransport = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (!usableTransport || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null

        val properties = manager.getLinkProperties(network) ?: return null
        val address = properties.linkAddresses.firstNotNullOfOrNull { link ->
            (link.address as? Inet4Address)?.hostAddress?.let { it to link.prefixLength }
        } ?: return null
        return Ipv4Network(
            localIPv4 = address.first,
            prefixLength = address.second,
            interfaceName = properties.interfaceName,
            network = network,
        )
    }
}
