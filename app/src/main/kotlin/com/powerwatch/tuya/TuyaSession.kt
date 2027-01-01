package com.powerwatch.tuya

import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom

/**
 * One open, authenticated TCP connection to a device. Metering devices push their power data point
 * every ~10-15 s and ignore refresh requests, so the poller keeps the connection open, sends a
 * heartbeat every few seconds and merges every pushed data point into [dps].
 */
class TuyaSession private constructor(
    private val sock: Socket,
    private val codec: TuyaCodec,
) : Closeable {

    /** Latest known value of every data point seen on this connection. */
    val dps = LinkedHashMap<String, Any?>()

    /** Wall-clock time of the last frame received (any kind, including heartbeat replies). */
    var lastRxMs: Long = System.currentTimeMillis()
        private set

    private val input = sock.getInputStream()
    private val output = sock.getOutputStream()

    private fun send(frame: ByteArray) { output.write(frame); output.flush() }

    fun heartbeat() = send(codec.encode(TuyaCmd.HEART_BEAT, ByteArray(0)))

    /**
     * Reads frames for up to [maxWaitMs]. Returns true as soon as a data point arrives, so a breaker
     * flip is reported immediately; false if none came in time.
     * Throws on a closed or unauthenticated connection.
     */
    fun poll(maxWaitMs: Int): Boolean {
        val end = System.currentTimeMillis() + maxWaitMs
        while (true) {
            val remaining = (end - System.currentTimeMillis()).toInt()
            if (remaining <= 0) return false
            val frame = readFrame(remaining) ?: return false
            lastRxMs = System.currentTimeMillis()
            val msg = codec.decode(frame)
            if (msg.cmd != TuyaCmd.DP_QUERY && msg.cmd != TuyaCmd.DP_QUERY_NEW && msg.cmd != TuyaCmd.STATUS) continue
            if (!msg.authentic) throw TuyaProtocolException("Reply failed authentication – wrong local key?")
            val pushed = TuyaLocalClient.parseDps(msg.body) ?: continue
            dps.putAll(pushed)
            return true
        }
    }

    /** Returns null if nothing started arriving within [waitMs]; once a frame starts it is read whole. */
    private fun readFrame(waitMs: Int): ByteArray? {
        sock.soTimeout = waitMs.coerceAtLeast(1)
        val first = try { input.read() } catch (_: SocketTimeoutException) { return null }
        if (first < 0) throw IOException("Connection closed by device")
        sock.soTimeout = 4000
        val prefixBytes = byteArrayOf(first.toByte()) + readFully(input, 3)
        val prefix = ((prefixBytes[0].toInt() and 0xFF) shl 24) or ((prefixBytes[1].toInt() and 0xFF) shl 16) or
            ((prefixBytes[2].toInt() and 0xFF) shl 8) or (prefixBytes[3].toInt() and 0xFF)
        val headerSize = TuyaFrame.headerSizeFor(prefix)
        val header = prefixBytes + readFully(input, headerSize - 4)
        val total = TuyaFrame.totalLength(header)
        return header + readFully(input, total - headerSize)
    }

    private fun readFully(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(buf, off, n - off)
            if (r < 0) throw IOException("Connection closed by device")
            off += r
        }
        return buf
    }

    override fun close() { try { sock.close() } catch (_: IOException) {} }

    companion object {
        private val random = SecureRandom()

        /** Connects, authenticates (3.4/3.5 handshake), asks for all data points and reads the first reply. */
        fun open(ep: TuyaEndpoint, timeoutMs: Int = 8000, newSocket: () -> Socket = { Socket() }): TuyaSession {
            val key = ep.localKey.toByteArray(Charsets.UTF_8)
            if (key.size != 16) throw TuyaProtocolException("Local key must be exactly 16 characters")
            val codec = TuyaCodec(ep.version, key)
            val sock = newSocket()
            try {
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(ep.ip, ep.port), minOf(timeoutMs, 4000))
                val s = TuyaSession(sock, codec)
                val deadline = System.currentTimeMillis() + timeoutMs

                fun nextFrame(): TuyaDecoded {
                    val left = (deadline - System.currentTimeMillis()).toInt()
                    val f = if (left > 0) s.readFrame(left) else null
                    return codec.decode(f ?: throw SocketTimeoutException("Timed out waiting for device"))
                }

                if (codec.needsHandshake) {
                    val nonce = ByteArray(16).also { random.nextBytes(it) }
                    s.send(codec.handshakeStart(nonce))
                    var resp = nextFrame()
                    while (resp.cmd != TuyaCmd.SESS_KEY_NEG_RESP) resp = nextFrame()
                    s.send(codec.handshakeFinish(resp, nonce))
                }

                if (ep.version == TuyaVersion.V33) {
                    val t = (System.currentTimeMillis() / 1000).toString()
                    val json = JSONObject()
                        .put("gwId", ep.deviceId).put("devId", ep.deviceId).put("uid", ep.deviceId).put("t", t)
                    s.send(codec.encode(TuyaCmd.DP_QUERY, json.toString().toByteArray()))
                } else {
                    s.send(codec.encode(TuyaCmd.DP_QUERY_NEW, "{}".toByteArray()))
                }

                // Wait for the first reply that carries data points.
                while (true) {
                    val msg = nextFrame()
                    if (msg.cmd != TuyaCmd.DP_QUERY && msg.cmd != TuyaCmd.DP_QUERY_NEW && msg.cmd != TuyaCmd.STATUS) continue
                    if (!msg.authentic) throw TuyaProtocolException("Reply failed authentication – wrong local key?")
                    val first = TuyaLocalClient.parseDps(msg.body)
                    if (first == null) {
                        if (msg.cmd != TuyaCmd.STATUS) {
                            throw TuyaProtocolException("Device replied: " + msg.body.toString(Charsets.UTF_8).take(120))
                        }
                        continue
                    }
                    s.dps.putAll(first)
                    s.lastRxMs = System.currentTimeMillis()
                    return s
                }
            } catch (e: Exception) {
                try { sock.close() } catch (_: IOException) {}
                throw e
            }
        }
    }
}
