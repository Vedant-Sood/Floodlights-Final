#!/usr/bin/env python3
"""Generate synthetic YOLOX geometry reference from desktop decode arithmetic.

No detector module, ONNX runtime, weights, OpenCV or recordings are loaded.
This checks formula parity, not OpenCV resize or NMS bit-exact parity.
"""

import math
import struct
import sys
from pathlib import Path

ASSET = Path(__file__).parent / "app/src/main/assets/yolox-geometry.csv"


def f32(value):
    return struct.unpack("f", struct.pack("f", value))[0]


def fixture(row, width, height, logw, logh):
    if row < 2704:
        stride, offset, cells = 8, row, 52
    elif row < 3380:
        stride, offset, cells = 16, row - 2704, 26
    else:
        stride, offset, cells = 32, row - 3380, 13
    scale = min(416 / width, 416 / height)
    tw, th = max(1, int(width * scale)), max(1, int(height * scale))
    cx, cy = (offset % cells) * stride, (offset // cells) * stride
    w, h = math.exp(f32(logw)) * stride, math.exp(f32(logh)) * stride
    clamp = lambda x: min(1.0, max(0.0, x))  # noqa: E731
    coords = (
        clamp((cx - w / 2) / tw),
        clamp((cy - h / 2) / th),
        clamp((cx + w / 2) / tw),
        clamp((cy + h / 2) / th),
    )
    return ",".join(map(str, (row, width, height, f32(logw), f32(logh), *coords)))


def generate():
    return (
        "# row,width,height,logw,logh,left,top,right,bottom\n"
        + "\n".join(
            fixture(*case)
            for case in (
                (541, 200, 100, math.log(5.2), math.log(2.6)),
                (2704 + 8 * 26 + 13, 416, 416, math.log(2), math.log(2)),
                (3380 + 6 * 13 + 6, 100, 200, math.log(2), math.log(1)),
            )
        )
        + "\n"
    )


if __name__ == "__main__":
    expected = generate()
    if "--write" in sys.argv:
        ASSET.write_text(expected)
    elif ASSET.read_text() != expected:
        raise SystemExit("YOLOX fixture differs from generated geometry reference")
    else:
        print("YOLOX synthetic geometry reference matches; OpenCV parity not exercised.")
