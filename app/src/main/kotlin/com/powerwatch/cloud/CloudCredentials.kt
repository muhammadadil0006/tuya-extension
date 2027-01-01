package com.powerwatch.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.powerwatch.BuildConfig
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class CloudConfig(val accessId: String, val accessSecret: String, val host: String)

/**
 * Optional Tuya cloud credentials for the history Sync button. The secret is encrypted with a key
 * that lives in the Android Keystore, so the stored value is useless off this phone.
 */
class CloudCredentials(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("cloud", Context.MODE_PRIVATE)

    /** Keys typed in Settings win; otherwise those compiled in from `.env`, if any. */
    fun load(): CloudConfig? = loadSaved() ?: CloudConfig(BuildConfig.TUYA_ACCESS_ID, BuildConfig.TUYA_ACCESS_SECRET, ENV_HOST)
        .takeIf { it.accessId.isNotBlank() && it.accessSecret.isNotBlank() }

    private fun loadSaved(): CloudConfig? {
        val id = prefs.getString(KEY_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        val blob = prefs.getString(KEY_SECRET, null) ?: return null
        val secret = runCatching { decrypt(blob) }.getOrNull() ?: return null
        return CloudConfig(id, secret, prefs.getString(KEY_HOST, DEFAULT_HOST) ?: DEFAULT_HOST)
    }

    fun savedAccessId(): String = prefs.getString(KEY_ID, null) ?: BuildConfig.TUYA_ACCESS_ID
    fun savedHost(): String = prefs.getString(KEY_HOST, null) ?: ENV_HOST

    fun save(c: CloudConfig) {
        prefs.edit()
            .putString(KEY_ID, c.accessId.trim())
            .putString(KEY_SECRET, encrypt(c.accessSecret.trim()))
            .putString(KEY_HOST, c.host.trim().removePrefix("https://").trimEnd('/').ifBlank { DEFAULT_HOST })
            .apply()
    }

    fun clear() { prefs.edit().remove(KEY_ID).remove(KEY_SECRET).remove(KEY_HOST).apply() }

    /** Optional remembered password for the Share-device QR; encrypted with the same Keystore key. */
    fun sharePassword(): String? = prefs.getString(KEY_SHARE_PW, null)?.let { runCatching { decrypt(it) }.getOrNull() }
    fun setSharePassword(p: String?) {
        prefs.edit().apply { if (p.isNullOrEmpty()) remove(KEY_SHARE_PW) else putString(KEY_SHARE_PW, encrypt(p)) }.apply()
    }

    fun lastSync(deviceId: String): Long? = prefs.getLong("sync_$deviceId", 0L).takeIf { it > 0 }
    fun setLastSync(deviceId: String, ts: Long) { prefs.edit().putLong("sync_$deviceId", ts).apply() }

    /** Start of the last day fully covered by a successful sync; the next sync only fetches from here. */
    fun syncedThrough(deviceId: String): Long? = prefs.getLong("through_$deviceId", 0L).takeIf { it > 0 }
    fun setSyncedThrough(deviceId: String, ts: Long) { prefs.edit().putLong("through_$deviceId", ts).apply() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): String {
        val (iv, ct) = blob.split(":").let { Base64.decode(it[0], Base64.NO_WRAP) to Base64.decode(it[1], Base64.NO_WRAP) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        return String(c.doFinal(ct), Charsets.UTF_8)
    }

    companion object {
        const val DEFAULT_HOST = "openapi.tuyaeu.com"
        private val ENV_HOST = BuildConfig.TUYA_API_HOST.ifBlank { DEFAULT_HOST }
        private const val ALIAS = "powerwatch_cloud"
        private const val KEY_ID = "access_id"
        private const val KEY_SECRET = "access_secret_enc"
        private const val KEY_HOST = "host"
        private const val KEY_SHARE_PW = "share_pw_enc"
    }
}
