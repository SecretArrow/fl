#!/usr/bin/env python3
"""Debug: which sr25519 model reproduces //Alice (d43593c7...) from the
32-zero-byte mini secret?"""
import hashlib

p = 2**255 - 19
d = (-121665 * pow(121666, p - 2, p)) % p
SQRT_M1 = pow(2, (p - 1) // 4, p)
ALICE = bytes.fromhex("d43593c715fdd31c61141abd04a99fd6822c8558854ccde39a5684e7a56da27d")

def is_neg(x):
    return (x % 2) == 1

def fe_abs(x):
    return p - x if is_neg(x) else x

def sqrt_ratio_i(u, v):
    v3 = v * v * v % p
    v7 = v3 * v3 % p * v % p
    r = u * v3 % p * pow(u * v7 % p, (p - 5) // 8, p) % p
    check = v * r % p * r % p
    correct = check == u % p
    flipped = check == (-u) % p
    flipped_i = check == (-u) * SQRT_M1 % p
    if flipped or flipped_i:
        r = r * SQRT_M1 % p
    return (correct or flipped, fe_abs(r))

def invsqrt(x):
    return sqrt_ratio_i(1, x)[1]

def sqrt_p58(x):
    r = pow(x, (p + 3) // 8, p)
    if r * r % p == x % p:
        return r
    r2 = r * SQRT_M1 % p
    if r2 * r2 % p == x % p:
        return r2
    return None

By = 4 * pow(5, p - 2, p) % p
x2 = (By * By - 1) % p * pow(d * By * By % p + 1, p - 2, p) % p
Bx = sqrt_p58(x2)
KNOWN_BX = 15112221349535400772501151409588531511454012693041857206046113283949847762202
if Bx != KNOWN_BX:
    Bx = p - Bx
assert Bx == KNOWN_BX
B = (Bx, By, 1, Bx * By % p)

def ext_add(P1, P2):
    X1, Y1, Z1, T1 = P1
    X2, Y2, Z2, T2 = P2
    k = 2 * d % p
    A = (Y1 - X1) * (Y2 - X2) % p
    Bv = (Y1 + X1) * (Y2 + X2) % p
    C = T1 * k % p * T2 % p
    D = Z1 * 2 % p * Z2 % p
    E = (Bv - A) % p
    F = (D - C) % p
    G = (D + C) % p
    H = (Bv + A) % p
    return (E * F % p, G * H % p, F * G % p, E * H % p)

def scalar_mult(s, P):
    Q = (0, 1, 1, 0)
    for bit in bin(s)[2:]:
        Q = ext_add(Q, Q)
        if bit == "1":
            Q = ext_add(Q, P)
    return Q

def ristretto_encode(P):
    X, Y, Z, T = P
    u1 = (Z + Y) % p * ((Z - Y) % p) % p
    u2 = X * Y % p
    I = invsqrt(u1 * u2 % p * u2 % p)
    den1 = u1 * I % p
    den2 = u2 * I % p
    z_inv = den1 * den2 % p * T % p
    ix0 = X * SQRT_M1 % p
    iy0 = Y * SQRT_M1 % p
    sq = sqrt_p58((-1 - d) % p)
    enchanted = den1 * pow(sq, p - 2, p) % p
    if is_neg(T * z_inv % p):
        X, Y = iy0, ix0
        den2 = enchanted
    if is_neg(X * z_inv % p):
        Y = (-Y) % p
    s = (Z - Y) % p * den2 % p
    return fe_abs(s).to_bytes(32, "little")

h = hashlib.sha512(bytes(32)).digest()
key = bytearray(h[0:32])
key[0] &= 248
key[31] &= 63
key[31] |= 64
a = int.from_bytes(key, "little")
print(f"a (clamped)            : {a}")
print(f"a//8                   : {a // 8}")
print(f"pub with s = a         : {ristretto_encode(scalar_mult(a, B)).hex()}")
print(f"pub with s = a//8      : {ristretto_encode(scalar_mult(a // 8, B)).hex()}")
print(f"pub with s = a//8, x2  : {ristretto_encode(scalar_mult(a // 8, B)).hex()}")
print(f"expected //Alice       : {ALICE.hex()}")

# maybe divide by cofactor = 8 via byte shift on the scalar bytes (same as //8)
# maybe dalek's is_negative is the OPPOSITE (even = negative)?
def ristretto_encode_inv(P):
    """variant: 'negative' == even"""
    def neg(x):
        return (x % 2) == 0
    def fab(x):
        return p - x if neg(x) else x
    X, Y, Z, T = P
    u1 = (Z + Y) % p * ((Z - Y) % p) % p
    u2 = X * Y % p
    _, I = sqrt_ratio_i(1, u1 * u2 % p * u2 % p)
    den1 = u1 * I % p
    den2 = u2 * I % p
    z_inv = den1 * den2 % p * T % p
    ix0 = X * SQRT_M1 % p
    iy0 = Y * SQRT_M1 % p
    sq = sqrt_p58((-1 - d) % p)
    enchanted = den1 * pow(sq, p - 2, p) % p
    if neg(T * z_inv % p):
        X, Y = iy0, ix0
        den2 = enchanted
    if neg(X * z_inv % p):
        Y = (-Y) % p
    s = (Z - Y) % p * den2 % p
    return fab(s).to_bytes(32, "little")

print(f"pub with s=a, inv-parity: {ristretto_encode_inv(scalar_mult(a, B)).hex()}")
print(f"pub with s=a//8, invpar : {ristretto_encode_inv(scalar_mult(a // 8, B)).hex()}")

# validate ristretto_encode independently: known ristretto255 test vector
# (RFC 9496): the encoding of the basepoint multiple... use the hash-to-group
# one-hot check: encode(2*B) etc. Instead check known vector: 2*B encodes to
# 6a493210f7499cd17fdf9ba1d1e2bce6436ae7b7d6936124fe6c7db7d3a1c8c7? (unverified)
# Better: RFC 9496 vectors - encodings of multiples of the basepoint:
# 1*B -> e2f2ae0a6abc4e71a884a961c500515f58e30b6aa582dd8db6a65945e08d2d76
# 2*B -> 6a493210f7499cd17fdf9ba1d1e2bce6436ae7b7d6936124fe6c7db7d3a1c8c7... need to confirm
# The RISTRETTO basepoint encoding (from dalek docs) is:
# RISTRETTO_BASEPOINT.compress() = e2f2ae0a6abc4e71a884a961c500515f58e30b6aa582dd8db6a65945e08d2d76
print(f"encode(B) ristretto     : {ristretto_encode(B).hex()}")
print("expected RISTRETTO_BASEPOINT compress: e2f2ae0a6abc4e71a884a961c500515f58e30b6aa582dd8db6a65945e08d2d76")
