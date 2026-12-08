"""Generate known-answer vectors from the tinytuya reference implementation.
Run: python gen_vectors.py > app/src/test/resources/vectors.json   (needs `pip install tinytuya`)
"""
import json, hmac, hashlib, base64, binascii
from tinytuya.core.message_helper import pack_message, TuyaMessage
from tinytuya.core.crypto_helper import AESCipher
from tinytuya.core import header as H

KEY = b"0123456789abcdef"            # 16-char local key
IV = b"0123456789ab"
h = lambda b: binascii.hexlify(b).decode()
out = {"key": KEY.decode(), "iv": h(IV)}

def msg(seq, cmd, payload, prefix, retcode=None, iv=None):
    return TuyaMessage(seq, cmd, retcode, payload, 0, True, prefix, iv)

# 1. v3.3: DP query frame = ECB(json), CRC32
q33 = json.dumps({"gwId": "dev1", "devId": "dev1", "uid": "dev1", "t": "1700000000"}, separators=(",", ":")).encode()
enc33 = AESCipher(KEY).encrypt(q33, use_base64=False)
out["v33_query"] = {"plain": q33.decode(), "frame": h(pack_message(msg(1, 10, enc33, H.PREFIX_55AA_VALUE)))}

# 2. v3.3 response: retcode(4) + ECB(json)
resp33 = json.dumps({"dps": {"1": 26045, "6": "AOgQAAeWAAAJ"}}, separators=(",", ":")).encode()
enc = AESCipher(KEY).encrypt(resp33, use_base64=False)
out["v33_response"] = {"plain": resp33.decode(), "frame": h(pack_message(msg(7, 10, enc, H.PREFIX_55AA_VALUE, retcode=0)))}

# 3. v3.4 HMAC frame: ECB(json) + HMAC-SHA256 with session key
sess34 = b"S" * 16
q34 = b"{}"
out["v34_query"] = {"sessionKey": h(sess34), "frame": h(pack_message(msg(3, 16, AESCipher(sess34).encrypt(q34, use_base64=False), H.PREFIX_55AA_VALUE), hmac_key=sess34))}

# 4. v3.5 6699 frame with fixed IV
q35 = b"{}"
out["v35_query"] = {"plain": "{}", "frame": h(pack_message(msg(2, 16, q35, H.PREFIX_6699_VALUE, iv=IV), hmac_key=KEY))}

# 5. Session key derivation
ln = bytes(range(16)); rn = bytes(range(100, 116))
xored = bytes(a ^ b for a, b in zip(ln, rn))
sk34 = AESCipher(KEY).encrypt(xored, False, pad=False)
sk35 = AESCipher(KEY).encrypt(xored, use_base64=False, pad=False, iv=ln[:12])[12:28]
out["session"] = {"localNonce": h(ln), "remoteNonce": h(rn), "sk34": h(sk34), "sk35": h(sk35)}

# 6. Full 3.5 handshake transcript (device side built with reference code)
resp_payload = rn + hmac.new(KEY, ln, hashlib.sha256).digest()
out["v35_hs_resp"] = h(pack_message(msg(1, 4, resp_payload, H.PREFIX_6699_VALUE, iv=IV), hmac_key=KEY))
out["v35_hs_resp_retcode"] = h(pack_message(msg(1, 4, resp_payload, H.PREFIX_6699_VALUE, retcode=0, iv=IV), hmac_key=KEY))
out["v35_hs_finish_expected"] = h(pack_message(msg(2, 5, hmac.new(KEY, rn, hashlib.sha256).digest(), H.PREFIX_6699_VALUE, iv=IV), hmac_key=KEY))
out["v35_hs_start_expected"] = h(pack_message(msg(1, 3, ln, H.PREFIX_6699_VALUE, iv=IV), hmac_key=KEY))

# 7. 3.5 DP response under the session key (with retcode)
dps = json.dumps({"dps": {"1": 26045, "6": "AOgQAAeWAAAJ", "16": True}}, separators=(",", ":")).encode()
out["v35_dp_response"] = {"plain": dps.decode(), "frame": h(pack_message(msg(3, 16, dps, H.PREFIX_6699_VALUE, retcode=0, iv=IV), hmac_key=sk35))}

# 8. UDP discovery broadcast (6699, fixed udp key)
udpkey = hashlib.md5(b"yGAdlopoPVldABfn").digest()
disc = json.dumps({"ip": "192.168.1.2", "gwId": "bf635cd51438b106cb66eq", "active": 2, "ability": 0, "mode": 0, "encrypt": True, "productKey": "rgc7g06m49dz1let", "version": "3.5"}, separators=(",", ":")).encode()
out["udp_6699"] = h(pack_message(msg(0, 0x13, disc, H.PREFIX_6699_VALUE, retcode=0, iv=IV), hmac_key=udpkey))
# legacy 6667 (3.3) announcement: ECB with udp key, retcode + crc
d33 = json.dumps({"ip": "192.168.1.9", "gwId": "oldplug", "version": "3.3"}, separators=(",", ":")).encode()
out["udp_55aa"] = h(pack_message(msg(0, 0x13, AESCipher(udpkey).encrypt(d33, use_base64=False), H.PREFIX_55AA_VALUE, retcode=0)))

# 9. phase_a packed value: 224.8 V, 1.942 A, 265 W  -> expected decode
raw = (2248).to_bytes(2, "big") + (1942).to_bytes(3, "big") + (265).to_bytes(3, "big")
out["phase"] = {"b64": base64.b64encode(raw).decode(), "volts": 224.8, "amps": 1.942, "watts": 265}
print(json.dumps(out, indent=1))
