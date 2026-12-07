#!/usr/bin/env python3
"""Generates reference QR matrices for verifying desktop/src/js/qr.js.

Uses the pure-Python `qrcode` package as the reference: for every version 1-10
x error-correction level x mask 0-7 x two payloads (full capacity + short), it
writes the module matrix to desktop/scripts/qr_reference.json.

The payloads are byte-mode (ASCII) so the reference encoder's chunk
optimization cannot switch modes (QRData is forced to MODE_8BIT_BYTE).
"""

import json
import os

import qrcode
from qrcode.constants import (
    ERROR_CORRECT_H,
    ERROR_CORRECT_L,
    ERROR_CORRECT_M,
    ERROR_CORRECT_Q,
    MODE_8BIT_BYTE,
)
from qrcode.util import QRData

HERE = os.path.dirname(os.path.abspath(__file__))

LEVELS = {
    "L": ERROR_CORRECT_L,
    "M": ERROR_CORRECT_M,
    "Q": ERROR_CORRECT_Q,
    "H": ERROR_CORRECT_H,
}

# byte-mode capacity (data codewords - 2 mode/count bytes for v1-9, -3 for v10+)
CAPACITY = {
    1: {"L": 17, "M": 14, "Q": 11, "H": 7},
    2: {"L": 32, "M": 26, "Q": 20, "H": 14},
    3: {"L": 53, "M": 42, "Q": 32, "H": 24},
    4: {"L": 78, "M": 62, "Q": 46, "H": 34},
    5: {"L": 106, "M": 84, "Q": 66, "H": 48},
    6: {"L": 134, "M": 106, "Q": 94, "H": 66},
    7: {"L": 154, "M": 122, "Q": 92, "H": 68},
    8: {"L": 192, "M": 152, "Q": 122, "H": 102},
    9: {"L": 230, "M": 180, "Q": 140, "H": 122},
    10: {"L": 271, "M": 213, "Q": 163, "H": 125},
}


def make_data(text):
    try:
        return QRData(text, mode=MODE_8BIT_BYTE, check=False)
    except TypeError:
        return QRData(text, mode=MODE_8BIT_BYTE)


def main():
    out = {}
    for version in range(1, 11):
        for level_name, ec in LEVELS.items():
            cap = CAPACITY[version][level_name]
            payloads = ["A" * cap]
            if cap > 16:
                payloads.append("hello world 123")
            for text in payloads:
                for mask in range(8):
                    qr = qrcode.QRCode(
                        version=version,
                        error_correction=ec,
                        mask_pattern=mask,
                        border=0,
                    )
                    qr.add_data(make_data(text))
                    qr.make(fit=False)
                    matrix = qr.get_matrix()
                    assert len(matrix) == version * 4 + 17, (
                        f"unexpected matrix size {len(matrix)} for v{version}"
                    )
                    out[f"{version}|{level_name}|{mask}|{text}"] = [
                        [1 if cell else 0 for cell in row] for row in matrix
                    ]

    path = os.path.join(HERE, "qr_reference.json")
    with open(path, "w") as f:
        json.dump(out, f)
    print(f"wrote {len(out)} reference matrices to {path}")

    # Also dump the RS block table if the package exposes it (used to fix
    # desktop/src/js/qr.js RS_BLOCKS when a mismatch is reported).
    import qrcode.main

    for name in ("RS_BLOCKS", "RS_BLOCK_OFFSET"):
        table = getattr(qrcode.main, name, None)
        if table is not None:
            dump = os.path.join(HERE, "rs_blocks_py.json")
            with open(dump, "w") as f:
                json.dump({str(k): v for k, v in table.items()}, f, indent=1)
            print(f"dumped qrcode.main.{name} to {dump}")
    print("qrcode module file:", qrcode.__file__)


if __name__ == "__main__":
    main()
