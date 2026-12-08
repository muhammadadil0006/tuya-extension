package com.powerwatch.tuya

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Low-level crypto primitives used by the Tuya LAN protocol. */
object TuyaCrypto {

    fun aesEcbEncrypt(key: ByteArray, data: ByteArray, pad: Boolean = true): ByteArray {
        val c = Cipher.getInstance(if (pad) "AES/ECB/PKCS5Padding" else "AES/ECB/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return c.doFinal(data)
    }

    fun aesEcbDecrypt(key: ByteArray, data: ByteArray, unpad: Boolean = true): ByteArray {
        val c = Cipher.getInstance(if (unpad) "AES/ECB/PKCS5Padding" else "AES/ECB/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return c.doFinal(data)
    }

    /** Returns ciphertext || 16-byte tag. */
    fun gcmEncrypt(key: ByteArray, iv: ByteArray, aad: ByteArray?, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        if (aad != null) c.updateAAD(aad)
        return c.doFinal(plain)
    }

    /** [cipherAndTag] is ciphertext || 16-byte tag. Throws on authentication failure. */
    fun gcmDecrypt(key: ByteArray, iv: ByteArray, aad: ByteArray?, cipherAndTag: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        if (aad != null) c.updateAAD(aad)
        return c.doFinal(cipherAndTag)
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    fun md5(data: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(data)

    fun xor(a: ByteArray, b: ByteArray): ByteArray {
        require(a.size == b.size) { "xor length mismatch" }
        return ByteArray(a.size) { (a[it].toInt() xor b[it].toInt()).toByte() }
    }

    /** Key used for UDP discovery broadcasts: md5("yGAdlopoPVldABfn"). */
    val udpDiscoveryKey: ByteArray by lazy { md5("yGAdlopoPVldABfn".toByteArray(Charsets.US_ASCII)) }
}
