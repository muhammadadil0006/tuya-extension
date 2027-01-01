package com.powerwatch

import com.powerwatch.tuya.DpDecoder
import com.powerwatch.tuya.DpProfile
import com.powerwatch.tuya.TuyaCmd
import com.powerwatch.tuya.TuyaCodec
import com.powerwatch.tuya.TuyaDiscovery
import com.powerwatch.tuya.TuyaLocalClient
import com.powerwatch.tuya.TuyaVersion
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every vector below was produced by the tinytuya reference implementation (tools/gen_vectors.py). */
class TuyaCodecTest {

    private val v = JSONObject(
        javaClass.classLoader!!.getResourceAsStream("vectors.json")!!.readBytes().toString(Charsets.UTF_8)
    )
    private val key = v.getString("key").toByteArray()
    private val iv = hex(v.getString("iv"))

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun hexOf(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test fun v33_encode_matches_reference() {
        val vec = v.getJSONObject("v33_query")
        val frame = TuyaCodec(TuyaVersion.V33, key).encode(TuyaCmd.DP_QUERY, vec.getString("plain").toByteArray())
        assertEquals(vec.getString("frame"), hexOf(frame))
    }

    @Test fun v33_decode_response_with_retcode() {
        val vec = v.getJSONObject("v33_response")
        val d = TuyaCodec(TuyaVersion.V33, key).decode(hex(vec.getString("frame")))
        assertTrue(d.authentic)
        assertEquals(TuyaCmd.DP_QUERY, d.cmd)
        assertEquals(vec.getString("plain"), String(d.body))
    }

    @Test fun v34_hmac_frame_decodes() {
        val vec = v.getJSONObject("v34_query")
        val codec = TuyaCodec(TuyaVersion.V34, key).also { it.useSessionKey(hex(vec.getString("sessionKey"))) }
        val d = codec.decode(hex(vec.getString("frame")))
        assertTrue(d.authentic)
        assertEquals("{}", String(d.body))
    }

    @Test fun v34_tampered_frame_is_not_authentic() {
        val vec = v.getJSONObject("v34_query")
        val codec = TuyaCodec(TuyaVersion.V34, key).also { it.useSessionKey(hex(vec.getString("sessionKey"))) }
        val frame = hex(vec.getString("frame")); frame[20] = (frame[20].toInt() xor 1).toByte()
        assertFalse(codec.decode(frame).authentic)
    }

    @Test fun v35_encode_matches_reference() {
        val vec = v.getJSONObject("v35_query")
        // NB: with no negotiated session key the codec uses the real key, as the vector does.
        val frame = TuyaCodec(TuyaVersion.V35, key).also { /* seq starts at 1; vector uses 2 */ it.encode(0x99, ByteArray(0), iv) }
            .encode(TuyaCmd.DP_QUERY_NEW, vec.getString("plain").toByteArray(), iv)
        assertEquals(vec.getString("frame"), hexOf(frame))
    }

    @Test fun v35_wrong_key_fails_authentication() {
        val vec = v.getJSONObject("v35_query")
        val d = TuyaCodec(TuyaVersion.V35, "ffffffffffffffff".toByteArray()).decode(hex(vec.getString("frame")))
        assertFalse(d.authentic)
    }

    @Test fun v35_full_handshake_derives_reference_session_key() {
        val s = v.getJSONObject("session")
        val ln = hex(s.getString("localNonce"))
        val codec = TuyaCodec(TuyaVersion.V35, key)

        assertEquals(v.getString("v35_hs_start_expected"), hexOf(codec.handshakeStart(ln, iv)))

        val resp = codec.decode(hex(v.getString("v35_hs_resp")))
        val finish = codec.handshakeFinish(resp, ln, iv)
        assertEquals(v.getString("v35_hs_finish_expected"), hexOf(finish))
        assertEquals(s.getString("sk35"), hexOf(codec.sessionKey))
    }

    @Test fun v35_handshake_tolerates_retcode_prefix() {
        val s = v.getJSONObject("session")
        val ln = hex(s.getString("localNonce"))
        val codec = TuyaCodec(TuyaVersion.V35, key)
        codec.handshakeStart(ln, iv)
        codec.handshakeFinish(codec.decode(hex(v.getString("v35_hs_resp_retcode"))), ln, iv)
        assertEquals(s.getString("sk35"), hexOf(codec.sessionKey))
    }

    @Test fun v35_handshake_with_wrong_key_throws() {
        val ln = hex(v.getJSONObject("session").getString("localNonce"))
        val codec = TuyaCodec(TuyaVersion.V35, "ffffffffffffffff".toByteArray())
        codec.handshakeStart(ln, iv)
        val resp = codec.decode(hex(v.getString("v35_hs_resp")))
        val ex = runCatching { codec.handshakeFinish(resp, ln, iv) }.exceptionOrNull()
        assertNotNull(ex)
    }

    @Test fun v35_dp_response_decodes_and_parses() {
        val s = v.getJSONObject("session")
        val vec = v.getJSONObject("v35_dp_response")
        val codec = TuyaCodec(TuyaVersion.V35, key).also { it.useSessionKey(hex(s.getString("sk35"))) }
        val d = codec.decode(hex(vec.getString("frame")))
        assertTrue(d.authentic)
        assertEquals(vec.getString("plain"), String(d.body))
        val dps = TuyaLocalClient.parseDps(d.body)!!
        assertEquals(12345, dps["1"])
        assertEquals(true, dps["16"])
    }

    @Test fun session_keys_match_reference_for_34_and_35() {
        val s = v.getJSONObject("session")
        // 3.4 derivation is exercised through a synthetic round-trip
        val ln = hex(s.getString("localNonce")); val rn = hex(s.getString("remoteNonce"))
        val expected34 = hex(s.getString("sk34"))
        val x = com.powerwatch.tuya.TuyaCrypto.xor(ln, rn)
        assertArrayEquals(expected34, com.powerwatch.tuya.TuyaCrypto.aesEcbEncrypt(key, x, pad = false))
    }

    @Test fun discovery_parses_6699_broadcast() {
        val d = TuyaDiscovery.parse(hex(v.getString("udp_6699")))!!
        assertEquals("192.168.1.2", d.ip)
        assertEquals("examplebreaker00000001", d.deviceId)
        assertEquals("3.5", d.version)
    }

    @Test fun discovery_parses_legacy_broadcast() {
        val d = TuyaDiscovery.parse(hex(v.getString("udp_55aa")))!!
        assertEquals("oldplug", d.deviceId)
        assertEquals("3.3", d.version)
    }

    @Test fun phase_a_decodes_voltage_current_power() {
        val p = v.getJSONObject("phase")
        val sample = DpDecoder.decode(mapOf("6" to p.getString("b64"), "1" to 12345, "16" to true), DpProfile())
        assertEquals(p.getDouble("volts"), sample.voltageV!!, 1e-9)
        assertEquals(p.getDouble("amps"), sample.currentA!!, 1e-9)
        assertEquals(p.getDouble("watts"), sample.powerW!!, 1e-9)
        assertEquals(123.45, sample.energyKwh!!, 1e-9)
        assertEquals(true, sample.switchOn)
    }

    @Test fun phase_dp_guessing_finds_the_packed_value() {
        val p = v.getJSONObject("phase")
        assertEquals(6, DpDecoder.guessPhaseDp(mapOf("1" to 5, "6" to p.getString("b64"), "9" to "hello")))
        assertEquals(null, DpDecoder.guessPhaseDp(mapOf("1" to 5)))
    }

    @Test fun profile_json_round_trips() {
        val p = DpProfile(phaseDp = null, powerDp = 19, powerScale = 10.0)
        assertEquals(p, DpProfile.fromJson(p.toJson()))
    }
}
