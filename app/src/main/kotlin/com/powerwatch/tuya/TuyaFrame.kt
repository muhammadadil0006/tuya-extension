package com.powerwatch.tuya

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.CRC32

class TuyaProtocolException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A decoded Tuya frame. [payload] is plaintext for 6699 frames and the raw (still encrypted)
 * bytes between header and trailer for 55AA frames. [authentic] is the CRC/HMAC/GCM-tag result.
 */
class TuyaMessage(
    val seqno: Long,
    val cmd: Int,
    val payload: ByteArray,
    val authentic: Boolean = true,
)

object TuyaCmd {
    const val SESS_KEY_NEG_START = 3
    const val SESS_KEY_NEG_RESP = 4
    const val SESS_KEY_NEG_FINISH = 5
    const val CONTROL = 7
    const val STATUS = 8
    const val HEART_BEAT = 9
    const val DP_QUERY = 0x0A
    const val CONTROL_NEW = 0x0D
    const val DP_QUERY_NEW = 0x10
    const val UPDATE_DPS = 0x12
}

/** Wire format of the two Tuya frame families: legacy 55AA (3.1–3.4) and 6699/AES-GCM (3.5). */
object TuyaFrame {
    const val PREFIX_55AA = 0x000055AA
    const val SUFFIX_55AA = 0x0000AA55
    const val PREFIX_6699 = 0x00006699
    const val SUFFIX_6699 = 0x00009966

    const val HEADER_55AA = 16
    const val HEADER_6699 = 18
    private const val MAX_PAYLOAD = 0x1000

    private val random = SecureRandom()

    /** Total frame size, given at least the first [headerSize] bytes; null if header incomplete. */
    fun headerSizeFor(prefix: Int): Int = when (prefix) {
        PREFIX_55AA -> HEADER_55AA
        PREFIX_6699 -> HEADER_6699
        else -> throw TuyaProtocolException("Bad frame prefix %08X".format(prefix))
    }

    fun totalLength(header: ByteArray): Int {
        val bb = ByteBuffer.wrap(header)
        val prefix = bb.getInt(0)
        val length = when (prefix) {
            PREFIX_55AA -> bb.getInt(12)
            PREFIX_6699 -> bb.getInt(14)
            else -> throw TuyaProtocolException("Bad frame prefix %08X".format(prefix))
        }
        if (length < 0 || length > MAX_PAYLOAD) throw TuyaProtocolException("Implausible frame length $length")
        return when (prefix) {
            PREFIX_55AA -> HEADER_55AA + length
            else -> HEADER_6699 + length + 4
        }
    }

    // ---- 55AA ------------------------------------------------------------------------------

    fun pack55AA(seqno: Long, cmd: Int, payload: ByteArray, hmacKey: ByteArray? = null): ByteArray {
        val trailer = if (hmacKey != null) 32 + 4 else 4 + 4
        val bb = ByteBuffer.allocate(HEADER_55AA + payload.size + trailer)
        bb.putInt(PREFIX_55AA).putInt(seqno.toInt()).putInt(cmd).putInt(payload.size + trailer)
        bb.put(payload)
        val signed = bb.array().copyOfRange(0, HEADER_55AA + payload.size)
        if (hmacKey != null) {
            bb.put(TuyaCrypto.hmacSha256(hmacKey, signed))
        } else {
            val crc = CRC32().apply { update(signed) }
            bb.putInt(crc.value.toInt())
        }
        bb.putInt(SUFFIX_55AA)
        return bb.array()
    }

    fun unpack55AA(data: ByteArray, hmacKey: ByteArray? = null): TuyaMessage {
        if (data.size < HEADER_55AA + 8) throw TuyaProtocolException("55AA frame too short")
        val bb = ByteBuffer.wrap(data)
        if (bb.getInt(0) != PREFIX_55AA) throw TuyaProtocolException("Not a 55AA frame")
        val seqno = bb.getInt(4).toLong() and 0xFFFFFFFFL
        val cmd = bb.getInt(8)
        val length = bb.getInt(12)
        val trailer = if (hmacKey != null) 32 + 4 else 4 + 4
        if (length < trailer || HEADER_55AA + length > data.size) throw TuyaProtocolException("55AA length mismatch")
        val signedEnd = HEADER_55AA + length - trailer
        val payload = data.copyOfRange(HEADER_55AA, signedEnd)
        val signed = data.copyOfRange(0, signedEnd)
        val authentic = if (hmacKey != null) {
            val expect = TuyaCrypto.hmacSha256(hmacKey, signed)
            expect.contentEquals(data.copyOfRange(signedEnd, signedEnd + 32))
        } else {
            val crc = CRC32().apply { update(signed) }
            (crc.value.toInt()) == bb.getInt(signedEnd)
        }
        return TuyaMessage(seqno, cmd, payload, authentic)
    }

    // ---- 6699 (protocol 3.5) -----------------------------------------------------------------

    fun pack6699(seqno: Long, cmd: Int, payload: ByteArray, key: ByteArray, iv: ByteArray? = null): ByteArray {
        val nonce = iv ?: ByteArray(12).also { random.nextBytes(it) }
        require(nonce.size == 12) { "GCM iv must be 12 bytes" }
        val length = 12 + payload.size + 16
        val header = ByteBuffer.allocate(HEADER_6699)
            .putInt(PREFIX_6699).putShort(0).putInt(seqno.toInt()).putInt(cmd).putInt(length)
            .array()
        val aad = header.copyOfRange(4, HEADER_6699)
        val sealed = TuyaCrypto.gcmEncrypt(key, nonce, aad, payload)
        return ByteBuffer.allocate(HEADER_6699 + length + 4)
            .put(header).put(nonce).put(sealed).putInt(SUFFIX_6699).array()
    }

    fun unpack6699(data: ByteArray, key: ByteArray): TuyaMessage {
        if (data.size < HEADER_6699 + 12 + 16 + 4) throw TuyaProtocolException("6699 frame too short")
        val bb = ByteBuffer.wrap(data)
        if (bb.getInt(0) != PREFIX_6699) throw TuyaProtocolException("Not a 6699 frame")
        val seqno = bb.getInt(6).toLong() and 0xFFFFFFFFL
        val cmd = bb.getInt(10)
        val length = bb.getInt(14)
        if (length < 28 || HEADER_6699 + length + 4 > data.size) throw TuyaProtocolException("6699 length mismatch")
        val aad = data.copyOfRange(4, HEADER_6699)
        val iv = data.copyOfRange(HEADER_6699, HEADER_6699 + 12)
        val sealed = data.copyOfRange(HEADER_6699 + 12, HEADER_6699 + length)
        return try {
            TuyaMessage(seqno, cmd, TuyaCrypto.gcmDecrypt(key, iv, aad, sealed), true)
        } catch (e: java.security.GeneralSecurityException) {
            TuyaMessage(seqno, cmd, ByteArray(0), false)
        }
    }
}
