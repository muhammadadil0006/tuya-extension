package com.powerwatch.tuya

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Finds a meter on the current Wi-Fi without relying on its UDP broadcast: probes every host on the
 * phone's subnet for the Tuya LAN port, then proves which one is ours by completing the handshake
 * with the device's local key (a different device cannot do that).
 */
object SubnetScanner {
    const val TUYA_PORT = 6668

    /** The phone's Wi-Fi IPv4 address and prefix length, or null when not on a LAN. */
    fun localNetwork(context: Context): Pair<String, Int>? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val net = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(net) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
        val la = cm.getLinkProperties(net)?.linkAddresses?.firstOrNull { it.address is Inet4Address && it.address.isSiteLocalAddress } ?: return null
        return la.address.hostAddress!! to la.prefixLength
    }

    /** Every host address in [ip]/[prefix] except the phone itself. Wide networks are cut to the phone's own /24. */
    fun hosts(ip: String, prefix: Int): List<String> {
        val p = ip.split(".").map { it.toIntOrNull() ?: return emptyList() }
        if (p.size != 4) return emptyList()
        val base = "${p[0]}.${p[1]}.${p[2]}"
        val lo: Int; val hi: Int
        if (prefix >= 24) {
            val size = 1 shl (32 - prefix)
            lo = (p[3] / size) * size; hi = lo + size - 1
        } else { lo = 0; hi = 255 }
        return (lo + 1 until hi).filter { it != p[3] }.map { "$base.$it" }
    }

    /** True for addresses a home router hands out (not a public internet address). */
    fun isPrivateIp(ip: String): Boolean {
        val p = ip.split(".").mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
    }

    suspend fun openPort(ips: List<String>, port: Int = TUYA_PORT, timeoutMs: Int = 400, parallel: Int = 48): List<String> =
        withContext(Dispatchers.IO) {
            val gate = Semaphore(parallel)
            coroutineScope {
                ips.map { host ->
                    async {
                        gate.withPermit {
                            try { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); host } } catch (_: Exception) { null }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        }

    /** Scans the Wi-Fi subnet and returns the IP of the device that accepts [localKey] for [deviceId], or null. */
    suspend fun findDevice(context: Context, deviceId: String, localKey: String, version: TuyaVersion): String? {
        val (ip, prefix) = localNetwork(context) ?: return null
        for (candidate in openPort(hosts(ip, prefix))) {
            val ok = withContext(Dispatchers.IO) {
                try { TuyaSession.open(TuyaEndpoint(deviceId, candidate, localKey, version), 3000).use { true } } catch (_: Exception) { false }
            }
            if (ok) return candidate
        }
        return null
    }
}
