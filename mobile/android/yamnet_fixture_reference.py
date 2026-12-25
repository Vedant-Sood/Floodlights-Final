#!/usr/bin/env python3
"""Check generated label and multirow-max fixtures; never imports a model runtime."""

import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "mobile/android/app/src/main/assets"


def f32(value):
    return struct.unpack("f", struct.pack("f", value))[0]


def labels():
    lines = (ROOT / "floodlight/models/audioset.yaml").read_text().splitlines()
    pairs = [line.split(": ", 1) for line in lines if line.strip() and not line.startswith("#")]
    return "# index|label\n" + "".join(f"{key}|{value}\n" for key, value in pairs)


def scores():
    cases = [(6, 0.2, 0.7, 0.4), (302, 0.9, 0.1, 0.3), (435, 0.0, 0.0, 0.0)]
    lines = ["# index,row0,row1,row2,max"]
    for index, *values in cases:
        actual = [f32(v) for v in values]
        lines.append(",".join(map(str, (index, *actual, max(actual)))))
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    outputs = {ASSETS / "yamnet-labels.txt": labels(), ASSETS / "yamnet-scores.csv": scores()}
    if "--write" in sys.argv:
        for path, text in outputs.items():
            path.write_text(text)
    elif any(path.read_text() != text for path, text in outputs.items()):
        raise SystemExit("YAMNet fixture differs from pinned labels or max reference")
    else:
        print("YAMNet generated label and multirow-max fixtures match local text and formulas.")
