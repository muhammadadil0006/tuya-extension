package com.powerwatch.tuya

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException

data class DiscoveredDevice(val ip: String, val deviceId: String, val version: String?, val productKey: String?)

/**
 * Passive discovery: Tuya devices broadcast a small UDP announcement every few seconds on ports
 * 6666 (plain) and 6667 (encrypted with a well-known key). Listening costs nothing and sends nothing.
 * The caller should hold a Wi-Fi MulticastLock, otherwise many phones drop broadcast traffic.
 */
object TuyaDiscovery {

    suspend fun discover(timeoutMs: Int = 8000): List<DiscoveredDevice> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredDevice>()
        val sockets = listOf(6666, 6667).mapNotNull { port ->
            try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(port))
                    soTimeout = 500
                }
            } catch (_: Exception) { null }
        }
        try {
            val end = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(4096)
            while (System.currentTimeMillis() < end) {
                for (s in sockets) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try { s.receive(pkt) } catch (_: SocketTimeoutException) { continue }
                    parse(buf.copyOf(pkt.length))?.let { found[it.deviceId] = it }
                }
            }
        } finally {
            sockets.forEach { it.close() }
        }
        found.values.toList()
    }

    fun parse(data: ByteArray): DiscoveredDevice? {
        val json: String = try {
            when {
                data.size < 4 -> return null
                data[2] == 0x66.toByte() && data[3] == 0x99.toByte() -> {
                    val m = TuyaFrame.unpack6699(data, TuyaCrypto.udpDiscoveryKey)
                    if (!m.authentic) return null
                    m.payload.toString(Charsets.UTF_8)
                }
                else -> {
                    val m = TuyaFrame.unpack55AA(data)
                    var p = m.payload
                    if (p.size % 16 == 4) p = p.copyOfRange(4, p.size)
                    if (p.isNotEmpty() && p[0] == '{'.code.toByte()) p.toString(Charsets.UTF_8)
                    else TuyaCrypto.aesEcbDecrypt(TuyaCrypto.udpDiscoveryKey, p).toString(Charsets.UTF_8)
                }
            }
        } catch (_: Exception) { return null }
        val start = json.indexOf('{')
        if (start < 0) return null
        return try {
            val o = JSONObject(json.substring(start))
            val ip = o.optString("ip")
            val id = o.optString("gwId").ifBlank { o.optString("devId") }
            if (ip.isBlank() || id.isBlank()) null
            else DiscoveredDevice(ip, id, o.optString("version").ifBlank { null }, o.optString("productKey").ifBlank { null })
        } catch (_: Exception) { null }
    }
}
