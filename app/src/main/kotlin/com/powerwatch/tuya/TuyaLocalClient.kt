package com.powerwatch.tuya

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class TuyaEndpoint(
    val deviceId: String,
    val ip: String,
    val localKey: String,
    val version: TuyaVersion,
    val port: Int = 6668,
)

/**
 * One-shot LAN query helper. Long-running monitoring uses [TuyaSession] directly.
 */
object TuyaLocalClient {

    /** How long to wait, after the first reply, for the device's periodic push of the metering DP. */
    private const val LIVE_WAIT_MS = 20_000

    /**
     * One-shot read used by "Test connection": opens a session, then waits (up to [LIVE_WAIT_MS])
     * for the device to push [liveDp], because metering data points are not part of the first reply.
     */
    suspend fun queryDps(ep: TuyaEndpoint, timeoutMs: Int = 8000, liveDp: Int = 6): Map<String, Any?> =
        withContext(Dispatchers.IO) { queryDpsBlocking(ep, timeoutMs, liveDp) }

    fun queryDpsBlocking(ep: TuyaEndpoint, timeoutMs: Int = 8000, liveDp: Int = 6): Map<String, Any?> =
        TuyaSession.open(ep, timeoutMs).use { s ->
            val end = System.currentTimeMillis() + LIVE_WAIT_MS
            var lastBeat = System.currentTimeMillis()
            while (!s.dps.containsKey(liveDp.toString()) && System.currentTimeMillis() < end) {
                s.poll(2000)
                if (System.currentTimeMillis() - lastBeat > 5000) { s.heartbeat(); lastBeat = System.currentTimeMillis() }
            }
            LinkedHashMap(s.dps)
        }

    /** Accepts `{"dps":{…}}` and the 3.4+ push shape `{"data":{"dps":{…}}}`. */
    fun parseDps(body: ByteArray): Map<String, Any?>? {
        val start = body.indexOf('{'.code.toByte())
        if (start < 0) return null
        val obj = try { JSONObject(String(body, start, body.size - start, Charsets.UTF_8)) } catch (_: Exception) { return null }
        val dps = obj.optJSONObject("dps") ?: obj.optJSONObject("data")?.optJSONObject("dps") ?: return null
        return dps.keys().asSequence().associateWith { k -> dps.get(k).takeUnless { it === JSONObject.NULL } }
    }
}
