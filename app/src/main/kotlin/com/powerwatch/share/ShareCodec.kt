package com.powerwatch.share

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** What a second phone needs to read one breaker over the LAN. Never contains Tuya cloud keys. */
data class SharedDevice(
    val id: String, val name: String, val ip: String, val localKey: String,
    val version: String, val profileJson: String,
)

class ShareException(message: String) : Exception(message)

/**
 * Packs a device into a short text for a QR code. The text is encrypted with a password (PBKDF2 →
 * AES-256-GCM), so a photo of the QR is useless without the password. Wrong password and tampering
 * are both caught by the GCM tag.
 */
object ShareCodec {
    const val PREFIX = "PW1:"
    const val MIN_PASSWORD = 6
    private const val ITERATIONS = 120_000
    private const val SALT = 16
    private const val IV = 12

    fun encode(d: SharedDevice, password: String, rnd: SecureRandom = SecureRandom()): String {
        require(password.length >= MIN_PASSWORD) { "Password must be at least $MIN_PASSWORD characters" }
        val json = JSONObject().put("v", 1).put("id", d.id).put("n", d.name).put("ip", d.ip)
            .put("k", d.localKey).put("ver", d.version).put("p", d.profileJson).toString()
        val salt = ByteArray(SALT).also(rnd::nextBytes)
        val iv = ByteArray(IV).also(rnd::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
        val ct = c.doFinal(deflate(json.toByteArray(Charsets.UTF_8)))
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(salt + iv + ct)
    }

    fun decode(text: String, password: String): SharedDevice {
        val t = text.trim()
        if (!t.startsWith(PREFIX)) throw ShareException("This is not a PowerWatch share code")
        val raw = try { Base64.getUrlDecoder().decode(t.removePrefix(PREFIX)) } catch (e: IllegalArgumentException) { throw ShareException("The share code is damaged") }
        if (raw.size < SALT + IV + 16) throw ShareException("The share code is damaged")
        val salt = raw.copyOfRange(0, SALT)
        val iv = raw.copyOfRange(SALT, SALT + IV)
        val ct = raw.copyOfRange(SALT + IV, raw.size)
        val plain = try {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }.doFinal(ct)
        } catch (e: GeneralSecurityException) { throw ShareException("Wrong password, or the code was changed") }
        return try {
            val j = JSONObject(String(inflate(plain), Charsets.UTF_8))
            SharedDevice(j.getString("id"), j.getString("n"), j.getString("ip"), j.getString("k"), j.getString("ver"), j.optString("p", ""))
        } catch (e: Exception) { throw ShareException("The share code is damaged") }
    }

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(f.generateSecret(PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)).encoded, "AES")
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION).apply { setInput(b); finish() }
        val out = ByteArrayOutputStream(); val buf = ByteArray(512)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end(); return out.toByteArray()
    }

    private fun inflate(b: ByteArray): ByteArray {
        val i = Inflater().apply { setInput(b) }
        val out = ByteArrayOutputStream(); val buf = ByteArray(512)
        while (!i.finished()) { val n = i.inflate(buf); if (n == 0 && (i.needsInput() || i.needsDictionary())) break; out.write(buf, 0, n) }
        i.end(); return out.toByteArray()
    }
}
