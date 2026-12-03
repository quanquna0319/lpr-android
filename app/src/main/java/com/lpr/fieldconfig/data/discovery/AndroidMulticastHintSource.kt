package com.lpr.fieldconfig.data.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import kotlin.coroutines.coroutineContext

/**
 * Passive multicast listener. It never sends a probe packet: the exact VZ discovery payload is
 * not verified. Datagrams are parsed defensively and reported only as hints.
 */
class AndroidMulticastHintSource(private val context: Context) : MulticastHintSource {
    override suspend fun collect(config: DiscoveryConfig, onHint: suspend (MulticastHint) -> Unit) = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE)
            as? android.net.wifi.WifiManager
        val lock = try {
            wifi?.createMulticastLock("lpr-discovery")?.apply {
                acquire()
            }
        } catch (t: Exception) {
            Log.w(TAG, "multicast lock unavailable: ${t.message}")
            null
        }

        val socket = MulticastSocket(null as SocketAddress?)
        val joined = mutableListOf<InetSocketAddress>()
        var networkInterface: java.net.NetworkInterface? = null
        try {
            socket.reuseAddress = true
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = manager?.activeNetwork
            val capabilities = network?.let { manager?.getNetworkCapabilities(it) }
            if (network != null && capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                network.bindSocket(socket)
            }
            socket.bind(InetSocketAddress(config.multicastPort))
            val interfaceName = network?.let { manager?.getLinkProperties(it) }?.interfaceName
            networkInterface = interfaceName?.let { runCatching { java.net.NetworkInterface.getByName(it) }.getOrNull() }

            config.multicastGroups.forEach { group ->
                val address = InetSocketAddress(InetAddress.getByName(group), config.multicastPort)
                if (networkInterface != null) socket.joinGroup(address, networkInterface)
                else @Suppress("DEPRECATION") socket.joinGroup(address.address)
                joined += address
            }

            val buffer = ByteArray(config.maxMulticastPacketBytes.coerceAtLeast(256))
            val deadline = SystemClock.elapsedRealtime() + config.multicastListenMs.coerceAtLeast(0)
            while (coroutineContext.isActive && SystemClock.elapsedRealtime() < deadline) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) break
                socket.soTimeout = minOf(500L, remaining).toInt().coerceAtLeast(1)
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    val sender = (packet.address as? Inet4Address)?.hostAddress
                    val group = config.multicastGroups.firstOrNull().orEmpty()
                    val hint = parseMulticastAnnouncement(
                        raw = packet.data.copyOfRange(packet.offset, packet.offset + packet.length),
                        sourceIPv4 = sender,
                        group = group,
                        atMillis = System.currentTimeMillis(),
                    )
                    if (hint != null) onHint(hint)
                } catch (_: SocketTimeoutException) {
                    // Expected: used only so cancellation can terminate the listener.
                } catch (t: Exception) {
                    Log.d(TAG, "malformed multicast datagram ignored: ${t.message}")
                }
            }
        } finally {
            joined.forEach { address ->
                runCatching {
                    if (networkInterface != null) socket.leaveGroup(address, networkInterface)
                    else @Suppress("DEPRECATION") socket.leaveGroup(address.address)
                }
            }
            runCatching { socket.close() }
            if (lock?.isHeld == true) runCatching { lock.release() }
        }
    }

    companion object {
        private const val TAG = "LanDiscovery"
    }
}

