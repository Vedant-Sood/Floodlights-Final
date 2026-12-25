#!/usr/bin/env python3
"""Selected generated reference samples from the documented mono resampling formulas.

Pure Python math/struct; no NumPy, audio device or desktop runtime is imported.
This mirrors the Kotlin double accumulation and is not a NumPy parity reference.
"""

import math
import struct
import sys
from pathlib import Path


def f32(v):
    return struct.unpack("<f", struct.pack("<f", v))[0]


def sample(kind, rate, block, i):
    if kind == "impulse":
        return 1.0 if block == 0 and i in (0, rate // 10 - 1) else 0.0
    return f32(0.5 * math.sin(2 * math.pi * 1000 * (block * (rate // 10) + i) / rate))


def calculate(kind, rate, block, k):
    n = rate // 10
    half = rate // 500
    size = 2 * half + 1
    taps = []
    for i in range(size):
        x = (i - half) * 14400.0 / rate
        sinc = 1.0 if x == 0 else math.sin(math.pi * x) / (math.pi * x)
        taps.append(sinc * (0.54 - 0.46 * math.cos(2 * math.pi * i / (2 * half))))
    total = sum(taps)
    kernel = [f32(x / total) for x in taps]

    def source(index):
        if index < 0:
            return 0.0
        b, j = divmod(index, n)
        if b > block:
            return 0.0
        return sample(kind, rate, b, j)

    def filtered(index):
        return f32(
            sum(
                source(block * n + index - 2 * half + j) * kernel[size - 1 - j] for j in range(size)
            )
        )

    position = k * rate / 16000
    lo = math.floor(position)
    hi = min(lo + 1, n - 1)
    a, b = filtered(lo), filtered(hi)
    return f32(a + (b - a) * (position - lo))


lines = ["# rate,kind,block,output_index,expected"]
for rate in (44100, 48000):
    for kind in ("impulse", "sine"):
        for block in (0, 1):
            for k in (0, 1, 30, 31, 32, 33, 34, 400, 799, 1598, 1599):
                lines.append(f"{rate},{kind},{block},{k},{calculate(kind, rate, block, k)!r}")
result = "\n".join(lines) + "\n"
fixture = Path(__file__).parent / "app/src/test/resources/resample/mono-formula.csv"
if "--write" in sys.argv:
    fixture.parent.mkdir(parents=True, exist_ok=True)
    fixture.write_text(result)
else:
    assert fixture.read_text() == result, "fixture differs from documented formula"
print(f"{len(lines) - 1} generated mono resampler samples verified")
