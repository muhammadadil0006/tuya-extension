package com.powerwatch.cloud

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

class TuyaCloudException(message: String, val code: Int? = null) : Exception(message)

/** Minimal blocking client for the Tuya OpenAPI: fetches a token, then signs each GET. Call off the main thread. */
class TuyaCloudClient(
    private val host: String,
    private val accessId: String,
    private val accessSecret: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var token: String? = null
    private var tokenExpiresAt = 0L

    /** Number of HTTP calls made, shown to the user after a sync. */
    var calls = 0
        private set

    fun get(path: String, query: Map<String, String> = emptyMap()): JSONObject {
        val t = ensureToken()
        return call(path, query, t)
    }

    /** Fetches a token; throws if the credentials or region are wrong. */
    fun checkCredentials() { ensureToken(force = true) }

    private fun ensureToken(force: Boolean = false): String {
        val cached = token
        if (!force && cached != null && clock() < tokenExpiresAt - 60_000L) return cached
        val res = call("/v1.0/token", mapOf("grant_type" to "1"), accessToken = "")
        val result = res.optJSONObject("result") ?: throw TuyaCloudException("No token in response")
        val tk = result.getString("access_token")
        token = tk
        tokenExpiresAt = clock() + result.optLong("expire_time", 7200L) * 1000L
        return tk
    }

    private fun call(path: String, query: Map<String, String>, accessToken: String): JSONObject {
        val t = clock().toString()
        val nonce = UUID.randomUUID().toString()
        val sts = TuyaSigner.stringToSign("GET", TuyaSigner.canonicalUrl(path, query))
        val sign = TuyaSigner.sign(accessId, accessToken, t, nonce, sts, accessSecret)
        val qs = if (query.isEmpty()) "" else "?" + query.toSortedMap().entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val conn = URL("https://$host$path$qs").openConnection() as HttpURLConnection
        calls++
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("client_id", accessId)
            conn.setRequestProperty("sign", sign)
            conn.setRequestProperty("t", t)
            conn.setRequestProperty("sign_method", "HMAC-SHA256")
            conn.setRequestProperty("nonce", nonce)
            if (accessToken.isNotEmpty()) conn.setRequestProperty("access_token", accessToken)
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = try { JSONObject(body) } catch (_: Exception) { throw TuyaCloudException("Unexpected reply (HTTP ${conn.responseCode})") }
            if (!json.optBoolean("success", false)) {
                val code = json.optInt("code", -1)
                throw TuyaCloudException(explain(code, json.optString("msg")), code)
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        fun explain(code: Int, msg: String): String = when (code) {
            1004 -> "Signature rejected. Check the Access ID, Access Secret and region."
            1010, 1011 -> "Token problem: $msg"
            1106 -> "Permission denied. Authorize the device-log service on the project and link your Smart Life account to it."
            2406 -> "The project isn't subscribed to the required service. Authorize it in the Tuya console."
            28841002 -> "Cloud plan has no access (trial may have ended): $msg"
            else -> "Tuya said: $msg (code $code)"
        }
    }
}
