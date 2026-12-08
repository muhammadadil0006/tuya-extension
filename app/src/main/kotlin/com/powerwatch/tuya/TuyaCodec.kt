package com.powerwatch.tuya

enum class TuyaVersion(val text: String) {
    V33("3.3"), V34("3.4"), V35("3.5");

    companion object {
        fun parse(s: String): TuyaVersion =
            entries.firstOrNull { it.text == s.trim() }
                ?: throw IllegalArgumentException("Unsupported Tuya protocol version '$s' (supported: 3.3, 3.4, 3.5)")
    }
}

/** A frame after decryption. [body] has retcode and the "3.x"+12 byte version header removed. */
class TuyaDecoded(val seqno: Long, val cmd: Int, val body: ByteArray, val authentic: Boolean)

/**
 * Version-aware encoder/decoder for one connection. Pure (no I/O), so it is unit-testable.
 * Holds the current key: the device's local key until a 3.4/3.5 session key is negotiated.
 */
class TuyaCodec(val version: TuyaVersion, private val realKey: ByteArray) {

    init { require(realKey.size == 16) { "Tuya local key must be 16 bytes" } }

    var sessionKey: ByteArray = realKey
        private set
    private var seq = 1L

    /** Test hook: pretend a handshake already produced [key]. */
    internal fun useSessionKey(key: ByteArray) { sessionKey = key }

    private val versionHeader: ByteArray =
        version.text.toByteArray(Charsets.US_ASCII) + ByteArray(12)

    private val noHeaderCmds = setOf(
        TuyaCmd.DP_QUERY, TuyaCmd.DP_QUERY_NEW, TuyaCmd.UPDATE_DPS, TuyaCmd.HEART_BEAT,
        TuyaCmd.SESS_KEY_NEG_START, TuyaCmd.SESS_KEY_NEG_RESP, TuyaCmd.SESS_KEY_NEG_FINISH, 0x40,
    )

    val needsHandshake: Boolean get() = version != TuyaVersion.V33

    fun encode(cmd: Int, payload: ByteArray, iv: ByteArray? = null): ByteArray {
        val s = seq++
        val withHeader =
            if (version != TuyaVersion.V33 && cmd !in noHeaderCmds) versionHeader + payload else payload
        return when (version) {
            TuyaVersion.V35 -> TuyaFrame.pack6699(s, cmd, withHeader, sessionKey, iv)
            TuyaVersion.V34 -> TuyaFrame.pack55AA(
                s, cmd, TuyaCrypto.aesEcbEncrypt(sessionKey, withHeader), hmacKey = sessionKey,
            )
            TuyaVersion.V33 -> {
                val enc = TuyaCrypto.aesEcbEncrypt(realKey, payload)
                TuyaFrame.pack55AA(s, cmd, if (cmd in noHeaderCmds) enc else versionHeader + enc)
            }
        }
    }

    fun decode(frame: ByteArray): TuyaDecoded {
        when (version) {
            TuyaVersion.V35 -> {
                val m = if (frame.size >= 4 && readPrefix(frame) == TuyaFrame.PREFIX_6699) {
                    TuyaFrame.unpack6699(frame, sessionKey)
                } else throw TuyaProtocolException("Expected 6699 frame for protocol 3.5")
                return TuyaDecoded(m.seqno, m.cmd, stripRetcode(m.cmd, m.payload), m.authentic)
            }
            TuyaVersion.V34 -> {
                val m = TuyaFrame.unpack55AA(frame, hmacKey = sessionKey)
                var p = m.payload
                if (p.size % 16 == 4) p = p.copyOfRange(4, p.size)
                val plain = tryEcbDecrypt(sessionKey, p)
                return TuyaDecoded(m.seqno, m.cmd, stripVersionHeader(plain), m.authentic)
            }
            TuyaVersion.V33 -> {
                val m = TuyaFrame.unpack55AA(frame)
                var p = m.payload
                if (p.size % 16 == 4) p = p.copyOfRange(4, p.size)
                if (startsWithVersion(p) && (p.size - 15) % 16 == 0) p = p.copyOfRange(15, p.size)
                val plain = tryEcbDecrypt(realKey, p)
                return TuyaDecoded(m.seqno, m.cmd, plain, m.authentic)
            }
        }
    }

    // ---- 3.4 / 3.5 session key negotiation ----------------------------------------------------

    /** Step 1: frame carrying our 16-byte nonce, protected by the real local key. */
    fun handshakeStart(localNonce: ByteArray, iv: ByteArray? = null): ByteArray {
        require(localNonce.size == 16)
        sessionKey = realKey
        return encode(TuyaCmd.SESS_KEY_NEG_START, localNonce, iv)
    }

    /**
     * Step 3: verify the device's response and produce the finish frame. After this call the
     * codec uses the negotiated session key for all further frames.
     */
    fun handshakeFinish(response: TuyaDecoded, localNonce: ByteArray, iv: ByteArray? = null): ByteArray {
        if (response.cmd != TuyaCmd.SESS_KEY_NEG_RESP) {
            throw TuyaProtocolException("Handshake: unexpected command ${response.cmd}")
        }
        if (!response.authentic) throw TuyaProtocolException("Handshake: response failed authentication – wrong local key?")
        var body = response.body
        if (body.size == 52) body = body.copyOfRange(4, 52)
        if (body.size < 48) throw TuyaProtocolException("Handshake: response too short (${body.size})")
        val remoteNonce = body.copyOfRange(0, 16)
        val expected = TuyaCrypto.hmacSha256(realKey, localNonce)
        if (!expected.contentEquals(body.copyOfRange(16, 48))) {
            throw TuyaProtocolException("Handshake: HMAC mismatch – wrong local key?")
        }
        val finish = encode(TuyaCmd.SESS_KEY_NEG_FINISH, TuyaCrypto.hmacSha256(realKey, remoteNonce), iv)
        sessionKey = deriveSessionKey(realKey, localNonce, remoteNonce)
        return finish
    }

    private fun deriveSessionKey(key: ByteArray, local: ByteArray, remote: ByteArray): ByteArray {
        val x = TuyaCrypto.xor(local, remote)
        return when (version) {
            TuyaVersion.V34 -> TuyaCrypto.aesEcbEncrypt(key, x, pad = false)
            TuyaVersion.V35 -> TuyaCrypto.gcmEncrypt(key, local.copyOfRange(0, 12), null, x).copyOfRange(0, 16)
            TuyaVersion.V33 -> key
        }
    }

    // ---- helpers ------------------------------------------------------------------------------

    private fun readPrefix(b: ByteArray) =
        ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)

    private fun startsWithVersion(p: ByteArray): Boolean =
        p.size >= 15 && p[0] == '3'.code.toByte() && p[1] == '.'.code.toByte()

    private fun stripVersionHeader(p: ByteArray): ByteArray =
        if (startsWithVersion(p) && p.size >= 15 && p.copyOfRange(3, 15).all { it == 0.toByte() }) {
            p.copyOfRange(15, p.size)
        } else p

    private fun tryEcbDecrypt(key: ByteArray, p: ByteArray): ByteArray =
        if (p.isNotEmpty() && p.size % 16 == 0) {
            try { TuyaCrypto.aesEcbDecrypt(key, p) } catch (_: Exception) { p }
        } else p // Devices answer errors in clear text

    /**
     * 6699 plaintext may carry a 4-byte return code, and (for pushes) the 3.5 version header.
     * JSON bodies are located by their opening brace; the 48-byte handshake body is length-checked.
     */
    private fun stripRetcode(cmd: Int, p: ByteArray): ByteArray {
        if (cmd == TuyaCmd.SESS_KEY_NEG_RESP) return p
        val brace = p.indexOf('{'.code.toByte())
        return if (brace in 1..19) p.copyOfRange(brace, p.size) else p
    }
}
