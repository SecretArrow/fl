#!/usr/bin/env python3
"""Fix the STORAGE_VALUE_FIXTURE literal in core/src/rpc.rs to the exact
160-hex-char (80-byte) little-endian System.Account value:
  nonce=119948, consumers=0, providers=1, sufficients=0,
  free=0x00003ec9f4ba739bb8a2f14b8d planck, reserved/miscFrozen/feeFrozen=0.
"""

PATH = "/home/z/my-project/core/src/rpc.rs"
SRC = open(PATH).read()

full = (
    "8cd40100"  # nonce = 119948 LE
    "00000000"  # consumers
    "01000000"  # providers = 1
    "00000000"  # sufficients
    "8d4bf1a2b89b73baf4c93e0000000000"  # free = 0x00003ec9f4ba739bb8a2f14b8d LE
    + "0" * 96  # reserved + miscFrozen + feeFrozen
)
assert len(full) == 160, len(full)
b = bytes.fromhex(full)
assert int.from_bytes(b[0:4], "little") == 119948
assert int.from_bytes(b[8:12], "little") == 1
assert int.from_bytes(b[16:32], "little") == 0x00003EC9F4BA739BB8A2F14B8D
assert all(x == 0 for x in b[32:80])

segments = [full[0:48], full[48:128], full[128:160]]
indent = " " * 8
literal = '"' + segments[0] + '\\\n'
for seg in segments[1:-1]:
    literal += indent + seg + '\\\n'
literal += indent + segments[-1] + '";'

import re
pattern = r'STORAGE_VALUE_FIXTURE:\s*&str\s*=\s*"(?:[^"\\]|\\\n\s*)*"'
new_src, count = re.subn(pattern, 'STORAGE_VALUE_FIXTURE: &str = ' + literal.replace("\\", "\\\\"), SRC, count=1)
assert count == 1, "fixture literal not found"
open(PATH, "w").write(new_src)
print("replaced STORAGE_VALUE_FIXTURE; verify below:")
check = open(PATH).read()
m = re.search(r'STORAGE_VALUE_FIXTURE:\s*&str\s*=\s*"((?:[^"\\]|\\\n\s*)*)"', check)
stripped = m.group(1).replace("\\\n", "").replace(" ", "")
print("stripped length:", len(stripped))
assert stripped == full
print("fixture verified: 160 hex chars, decodes to the expected 80-byte value")
