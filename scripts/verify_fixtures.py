#!/usr/bin/env python3
"""Cross-check the live-verified FLOP fixtures before encoding them into Rust tests.

Verifies (with hashlib only, no external deps):
  1. SS58 encode of the two validated pubkeys (base58 + blake2b-512 checksum).
  2. System.Account storage key = twox128("System") ++ twox128("Account") ++ blake2_128(pub) ++ pub.
  3. The 80-byte System.Account value fixture decode (nonce / free / planck formatting).
  4. planck_to_flop_string cases (mirrors the Rust implementation in core/src/lib.rs).
  5. base64url unpadded sanity vector.
"""
import hashlib
import base64

B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"


def b58encode(data: bytes) -> str:
    n = int.from_bytes(data, "big")
    out = ""
    while n > 0:
        n, r = divmod(n, 58)
        out = B58[r] + out
    for b in data:
        if b == 0:
            out = B58[0] + out
        else:
            break
    return out


def ss58_encode(pub: bytes, fmt: int) -> str:
    body = bytes([fmt & 0x3F]) if fmt < 64 else bytes([(fmt & 0x3F) | 0x40, (fmt >> 6) & 0x3F])
    body = body + pub
    checksum = hashlib.blake2b(b"SS58PRE" + body, digest_size=64).digest()[:2]
    return b58encode(body + checksum)


def twox128(data: bytes) -> bytes:
    out = hashlib.blake2b  # placeholder, replaced below
    raise RuntimeError("see xxh below")


def xxh64(data: bytes, seed: int) -> int:
    # pure-python xxhash64 (one-shot), matching xxHash spec
    P1, P2, P3, P4, P5 = (0x9E3779B185EBCA87, 0xC2B2AE3D27D4EB4F, 0x165667B19E3779F9,
                         0x85EBCA77C2B2AE63, 0x27D4EB2F165667C5)
    M = 0xFFFFFFFFFFFFFFFF

    def rol(x, r):
        return ((x << r) | (x >> (64 - r))) & M

    def round_(acc, inp, k):
        return (rol((acc + inp * k) & M, 31) * k) & M

    def merge_round(acc, val):
        acc ^= val
        acc = (acc * P1) & M
        return acc

    n = len(data)
    if n >= 32:
        v1, v2, v3, v4 = (seed + P1 + P2) & M, (seed + P2) & M, seed & M, (seed - P1) & M
        i = 0
        while i + 32 <= n:
            v1 = round_(v1, int.from_bytes(data[i:i + 8], "little"), P2)
            v2 = round_(v2, int.from_bytes(data[i + 8:i + 16], "little"), P2)
            v3 = round_(v3, int.from_bytes(data[i + 16:i + 24], "little"), P2)
            v4 = round_(v4, int.from_bytes(data[i + 24:i + 32], "little"), P2)
            i += 32
        h = (rol(v1, 1) + rol(v2, 7) + rol(v3, 12) + rol(v4, 18)) & M
        for v in (v1, v2, v3, v4):
            h = merge_round(h, v)
        h = (h + n) & M
        rest = data[i:]
    else:
        h = (seed + P5 + n) & M
        rest = data
    for j in range(0, len(rest), 8):
        k = int.from_bytes(rest[j:j + 8].ljust(8, b"\0"), "little")
        h ^= round_(0, k, P2)
        h = (rol(h, 27) * P1 + P4) & M
    for j in range((len(rest) // 8) * 8, (len(rest) // 8) * 8 + (len(rest) % 8)):
        h = (h + rest[j] * P5) & M
        h = rol(h, 11) * P1 & M
    h ^= h >> 33
    h = (h * P2) & M
    h ^= h >> 29
    h = (h * P3) & M
    h ^= h >> 32
    return h


def twox128(data: bytes) -> bytes:
    return xxh64(data, 0).to_bytes(8, "little") + xxh64(data, 1).to_bytes(8, "little")


def blake2_128(data: bytes) -> bytes:
    return hashlib.blake2b(data, digest_size=16).digest()


def planck_to_flop(planck: int) -> str:
    unit = 10 ** 18
    whole, frac = divmod(planck, unit)
    if frac == 0:
        return str(whole)
    f = format(frac, "018d")[:6].rstrip("0")
    return str(whole) if f == "" else f"{whole}.{f}"


ALICE_PUB = bytes.fromhex("d43593a715fdd31c61141abd04a99fd6822c8558854ccde39a5684e7a56da27d")
FAUCET_PUB = bytes.fromhex("18098fdc62cf4e1b65ec830307180bad84e10561e853183f9d48c24c088da625")
KEY_HEX = "26aa394eea5630e07c48ae0c9558cef7b99d880ec681799c0cf30e8886371da91c8b50ff941008b0d046b07c7ab6237918098fdc62cf4e1b65ec830307180bad84e10561e853183f9d48c24c088da625"
VAL_HEX = ("8cd401000000000001000000000000008d4bf1a2b89b73baf4c93e0000000000000000000000"
           "000000000000000000000000000000000000000000000000000000000000000000000000000000000080")

print("== SS58 ==")
a1 = ss58_encode(ALICE_PUB, 42)
a2 = ss58_encode(FAUCET_PUB, 42)
print("alice  ->", a1, a1 == "5GrwvaEF5zXb26Fz9rcQpDWS57CtERHpNehXCPcNoHGKutQY")
print("faucet ->", a2, a2 == "5CcDr5BcVWGqdyk7EK3S43PPd4E1yTFHPMGjtjqvRLttgXtw")

print("== storage key ==")
key = twox128(b"System") + twox128(b"Account") + blake2_128(FAUCET_PUB) + FAUCET_PUB
key_hex = key.hex()
print("built  ->", key_hex)
print("matches:", key_hex == KEY_HEX)

print("== storage value ==")
val = bytes.fromhex(VAL_HEX)
print("value len bytes:", len(val))
nonce = int.from_bytes(val[0:4], "little")
free = int.from_bytes(val[16:32], "little")
reserved = int.from_bytes(val[32:48], "little")
print("nonce:", nonce, nonce == 119948)
print("free planck:", free)
print("free == 0x3ec9f4ba739bb8a2f14b8d:", free == 0x00003EC9F4BA739BB8A2F14B8D)
print("free formatted:", planck_to_flop(free), "starts 75905:", planck_to_flop(free).startswith("75905"))
print("reserved:", reserved)

print("== planck_to_flop cases ==")
for p in (0, 10 ** 18, 15 * 10 ** 17, 15 * 10 ** 17 + 123456789012345678):
    print(p, "->", planck_to_flop(p))

print("== base64url unpadded ==")
v = base64.urlsafe_b64encode(bytes([0xFB, 0xFF, 0xBF])).rstrip(b"=").decode()
print("[0xFB,0xFF,0xBF] ->", v, v == "-_-_")
