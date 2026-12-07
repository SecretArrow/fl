#!/usr/bin/env python3
"""Regenerate the FL Toolkit desktop icons.

Draws the brand mark — a dark navy rounded square (#0B0F1A) with a cyan→violet
lightning bolt (same polygon as the Android vector drawable, viewport 100x100:
M58,20 L34,58 L48,58 L44,88 L72,46 L57,46 Z) — and writes the icon set used by
`tauri.conf.json`:

    32x32.png, 128x128.png, 128x128@2x.png (256), icon.png (512), icon.ico

CI never runs this script: the generated PNGs/ICO are committed and the GitHub
Actions workflow only builds with tauri/cargo. Run it manually when the brand
mark changes:

    python3 gen_icons.py          # any python3 with Pillow (PIL) installed

Sandbox note: /usr/bin/python3 has no Pillow (PEP 668 blocks --user installs);
the project venv python (`python3` on PATH) is used instead.
"""

import os

from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))

BG = (11, 15, 26, 255)        # #0B0F1A dark navy
CYAN = (34, 211, 238, 255)    # #22D3EE primary
VIOLET = (139, 92, 246, 255)  # #8B5CF6 secondary

# Lightning bolt polygon from the Android vector drawable (0..100 viewport).
BOLT = [(58, 20), (34, 58), (48, 58), (44, 88), (72, 46), (57, 46)]


def lerp(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3)) + (255,)


def render(size, supersample=4):
    """Render the icon at `size`, drawing 4x larger and downscaling (AA)."""
    s = size * supersample
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, s - 1, s - 1], radius=int(s * 0.22), fill=BG)

    # Bolt silhouette as a mask, then a vertical cyan→violet gradient through it.
    mask = Image.new("L", (s, s), 0)
    md = ImageDraw.Draw(mask)
    k = s / 100.0
    md.polygon([(x * k, y * k) for (x, y) in BOLT], fill=255)

    grad = Image.new("RGBA", (s, s))
    gd = ImageDraw.Draw(grad)
    for y in range(s):
        gd.line([(0, y), (s, y)], fill=lerp(CYAN, VIOLET, y / (s - 1)))

    img.paste(grad, (0, 0), mask)
    return img.resize((size, size), Image.LANCZOS)


def main():
    for size, name in [
        (32, "32x32.png"),
        (128, "128x128.png"),
        (256, "128x128@2x.png"),
        (512, "icon.png"),
    ]:
        path = os.path.join(HERE, name)
        render(size).save(path)
        print(f"{name}: {os.path.getsize(path)} bytes")

    ico = os.path.join(HERE, "icon.ico")
    render(256).save(ico, sizes=[(16, 16), (32, 32), (48, 48), (256, 256)])
    print(f"icon.ico: {os.path.getsize(ico)} bytes")


if __name__ == "__main__":
    main()
