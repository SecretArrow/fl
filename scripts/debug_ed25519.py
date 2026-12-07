#!/usr/bin/env python3
"""Debug ed25519 signing vs RFC 8032 vectors using the validated field/point
arithmetic from debug_sr25519.py."""
import hashlib

exec(open("/home/z/my-project/scripts/debug_sr25519.py").read().split("h = hashlib")[0])

l = 2**252 + 2774231777737235353585193779088364204893

def encode_point_ed(a):
    X, Y, Z, T = scalar_mult(a, B)
    y = Y * pow(Z, p - 2, p) % p
    x = X * pow(Z, p - 2, p) % p
    return (y | ((x & 1) << 255)).to_bytes(32, "little")

def ed25519_sign(secret, msg):
    h = hashlib.sha512(secret).digest()
    a = bytearray(h[0:32])
    a[0] &= 248
    a[31] &= 63
    a[31] |= 64
    ai = int.from_bytes(a, "little")
    prefix = h[32:64]
    pub = encode_point_ed(ai)
    r = int.from_bytes(hashlib.sha512(prefix + msg).digest(), "little") % l
    R = encode_point_ed(r)
    k = int.from_bytes(hashlib.sha512(R + pub + msg).digest(), "little") % l
    S = (r + k * ai) % l
    return pub, R + S.to_bytes(32, "little")

T1_SEC = bytes.fromhex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
T1_PUB = bytes.fromhex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
pub, sig = ed25519_sign(T1_SEC, b"")
print("computed pub:", pub.hex())
print("expected pub:", T1_PUB.hex())
print("MATCH pub" if pub == T1_PUB else "MISMATCH pub")
print("computed sig:", sig.hex())
print("expected sig: e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")
EOF_MARKER = True
