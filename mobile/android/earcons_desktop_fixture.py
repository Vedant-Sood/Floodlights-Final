#!/usr/bin/env python3
"""Compare sampled desktop earcon values with the Android fixture; plays nothing."""

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.io.earcons import synthesize  # noqa: E402

FIXTURE = Path(__file__).parent / "app/src/test/resources/earcons/desktop-earcons.csv"


def generate() -> str:
    lines = ["# name,sample_count,index,value at 24 kHz"]
    for name, samples in synthesize().items():
        lines += [f"{name},{len(samples)},{i},{samples[i]:.9f}" for i in range(0, len(samples), 61)]
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    text = generate()
    if "--write" in sys.argv:
        FIXTURE.write_text(text)
    elif FIXTURE.read_text() != text:
        raise SystemExit("Desktop earcon fixture mismatch")
    else:
        print("Desktop earcon samples match the Android fixture; no audio was played.")
