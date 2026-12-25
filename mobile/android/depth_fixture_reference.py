#!/usr/bin/env python3
"""Generated desktop dimension/RGB formula fixtures; no OpenCV, runtime or model."""

import math
import struct
from pathlib import Path

ASSET = Path(__file__).parent / "app/src/main/assets/depth-contract.csv"
OUTPUT_ASSET = Path(__file__).parent / "app/src/main/assets/depth-output.csv"


def f32(x):
    return struct.unpack("f", struct.pack("f", x))[0]


def row(width, height, b, g, r):
    scale = 224 / max(width, height)
    tw = max(14, 14 * round(width * scale / 14))
    th = max(14, 14 * round(height * scale / 14))
    values = [
        f32(f32(f32(v / 255) - f32(m)) / f32(s))
        for v, m, s in zip((r, g, b), (0.485, 0.456, 0.406), (0.229, 0.224, 0.225), strict=True)
    ]
    return ",".join(map(str, (width, height, tw, th, b, g, r, *values)))


def generate():
    cases = [
        (320, 180, 0, 127, 255),
        (200, 100, 12, 45, 197),
        (5, 32, 255, 0, 127),
        (7, 32, 100, 200, 50),
    ]
    return (
        "# width,height,target_w,target_h,b,g,r,norm_r,norm_g,norm_b\n"
        + "\n".join(row(*c) for c in cases)
        + "\n"
    )


def generate_output():
    # Generated 126x224 input: the same 0..1 horizontal ramp on every row.
    source = [f32(x / 223) for x in range(224)]
    values = []
    for x in range(96):
        position = (x + 0.5) * 224 / 96 - 0.5
        low = math.floor(position)
        fraction = position - low
        a, b = source[max(0, min(223, low))], source[max(0, min(223, low + 1))]
        values.append(f32(a * (1 - fraction) + b * fraction))
    sorted_values = sorted(values * 54)

    def percentile(p):
        index = (len(sorted_values) - 1) * p
        low = math.floor(index)
        return sorted_values[low] + (sorted_values[low + 1] - sorted_values[low]) * (index - low)

    far, near = percentile(0.02), percentile(0.98)
    return (
        "# x,raw,normalized\n"
        + "\n".join(
            f"{x},{values[x]},{f32(max(0.0, min(1.0, (values[x] - far) / (near - far))))}"
            for x in (0, 1, 24, 48, 72, 94, 95)
        )
        + "\n"
    )


if __name__ == "__main__":
    import sys

    expected = generate()
    expected_output = generate_output()
    if "--write" in sys.argv:
        ASSET.write_text(expected)
        OUTPUT_ASSET.write_text(expected_output)
    elif ASSET.read_text() != expected or OUTPUT_ASSET.read_text() != expected_output:
        raise SystemExit("Depth fixture differs from formula reference")
    else:
        print(
            "Depth generated dimensions and normalization match reference; "
            "OpenCV parity not exercised."
        )
