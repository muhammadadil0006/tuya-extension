package com.powerwatch.cloud

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Request signing for the Tuya OpenAPI (HMAC-SHA256, "new signature" scheme). */
object TuyaSigner {
    /** SHA-256 of an empty body, used for GET requests. */
    val EMPTY_SHA256: String = sha256Hex(ByteArray(0))

    fun sha256Hex(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Path plus query sorted by key, values un-encoded, as the signature requires. */
    fun canonicalUrl(path: String, query: Map<String, String>): String =
        if (query.isEmpty()) path
        else path + "?" + query.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }

    fun stringToSign(method: String, url: String, bodySha256: String = EMPTY_SHA256): String =
        "$method\n$bodySha256\n\n$url"

    /** [accessToken] is empty for the token request itself. */
    fun sign(clientId: String, accessToken: String, t: String, nonce: String, stringToSign: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val raw = mac.doFinal((clientId + accessToken + t + nonce + stringToSign).toByteArray(Charsets.UTF_8))
        return raw.joinToString("") { "%02X".format(it) }
    }
}
