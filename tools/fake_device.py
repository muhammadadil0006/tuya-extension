"""Fake Tuya protocol-3.5 energy meter for testing PowerWatch without real hardware.

Built on the tinytuya reference codec, so it exercises PowerWatch against an independent
implementation. Usage:  python fake_device.py [--retcode-in-handshake] [--port 6668]
Local key: 0123456789abcdef   Device id: fakebreaker0000000001
"""
import argparse, base64, hashlib, hmac, json, math, os, random, socket, struct, threading, time
from tinytuya.core.message_helper import TuyaMessage, pack_message, parse_header, unpack_message
from tinytuya.core.crypto_helper import AESCipher
from tinytuya.core import header as H

KEY = b"0123456789abcdef"
DEV_ID = "fakebreaker0000000001"
T0 = time.time()
counter = [26045]
lock = threading.Lock()


def phase_value(t):
    watts = int(265 + 180 * math.sin(t / 45.0) + random.randint(-12, 12) + (700 if int(t) % 300 < 20 else 0))
    volts10 = 2248 + random.randint(-6, 6)
    mamps = int(watts / (volts10 / 10.0) * 1000 * 1.35)
    raw = volts10.to_bytes(2, "big") + mamps.to_bytes(3, "big") + watts.to_bytes(3, "big")
    return base64.b64encode(raw).decode(), watts


def recv_exact(conn, n):
    buf = b""
    while len(buf) < n:
        chunk = conn.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("closed")
        buf += chunk
    return buf


def read_msg(conn, key):
    head = recv_exact(conn, 18)
    hdr = parse_header(head)
    rest = recv_exact(conn, hdr.total_length - 18)
    return unpack_message(head + rest, hmac_key=key, header=hdr, no_retcode=True)


def send(conn, seq, cmd, payload, key, retcode=0):
    msg = TuyaMessage(seq, cmd, retcode, payload, 0, True, H.PREFIX_6699_VALUE, None)
    conn.sendall(pack_message(msg, hmac_key=key))


def handle(conn, addr, hs_retcode):
    print(f"[{addr[0]}] connected", flush=True)
    conn.settimeout(10)
    key = KEY
    local_nonce = remote_nonce = None
    seq = 0
    try:
        while True:
            m = read_msg(conn, key)
            if not m.crc_good:
                print(f"[{addr[0]}] BAD AUTH on cmd {m.cmd}", flush=True)
                return
            if m.cmd == 3:
                local_nonce = m.payload
                remote_nonce = os.urandom(16)
                resp = remote_nonce + hmac.new(KEY, local_nonce, hashlib.sha256).digest()
                send(conn, seq := seq + 1, 4, resp, KEY, retcode=0 if hs_retcode else None)
                print(f"[{addr[0]}] handshake step 1 ok", flush=True)
            elif m.cmd == 5:
                if m.payload != hmac.new(KEY, remote_nonce, hashlib.sha256).digest():
                    print(f"[{addr[0]}] handshake finish MISMATCH", flush=True)
                    return
                x = bytes(a ^ b for a, b in zip(local_nonce, remote_nonce))
                key = AESCipher(KEY).encrypt(x, use_base64=False, pad=False, iv=local_nonce[:12])[12:28]
                print(f"[{addr[0]}] session key established", flush=True)
            elif m.cmd == 0x10:
                b64, watts = phase_value(time.time() - T0)
                with lock:
                    counter[0] += 1
                    c = counter[0]
                dps = {"dps": {"1": c, "6": b64, "16": True, "15": 0, "103": 32}}
                send(conn, seq := seq + 1, 0x10, json.dumps(dps, separators=(",", ":")).encode(), key)
                print(f"[{addr[0]}] DP query -> {watts} W, counter {c/100:.2f} kWh", flush=True)
            else:
                print(f"[{addr[0]}] ignoring cmd {m.cmd}", flush=True)
    except (ConnectionError, socket.timeout):
        pass
    finally:
        conn.close()


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=6668)
    ap.add_argument("--retcode-in-handshake", action="store_true")
    a = ap.parse_args()
    srv = socket.socket()
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", a.port))
    srv.listen(5)
    print(f"fake 3.5 device {DEV_ID} listening on :{a.port}  key={KEY.decode()}", flush=True)
    while True:
        c, addr = srv.accept()
        threading.Thread(target=handle, args=(c, addr, a.retcode_in_handshake), daemon=True).start()
