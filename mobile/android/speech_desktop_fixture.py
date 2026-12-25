#!/usr/bin/env python3
"""Compare desktop speech features with the Android fixture on a generated chirp."""

import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.models.adapters.commands import log_mel  # noqa: E402

FIXTURE = Path(__file__).parent / "app/src/test/resources/voice/desktop-features.csv"


def generate() -> str:
    """The Kotlin test makes the same sound: a rising tone that also fades in."""
    t = np.arange(8000) / 16000
    pcm = (0.5 * t * np.sin(2 * np.pi * (200 * t + 3000 * t * t))).astype(np.float32)
    mel = log_mel(pcm)[0]
    lines = ["# frame|80 band values, rounded"]
    for frame in (0, 1, 7, 20, 33, 49, 50, 51, 52, 2999):
        lines.append(f"{frame}|" + ",".join(f"{v:.3f}" for v in mel[:, frame]))
    return "\n".join(lines) + "\n"


def close(a: str, b: str) -> bool:
    rows = [[x.split("|") for x in text.splitlines()[1:]] for text in (a, b)]
    if [r[0] for r in rows[0]] != [r[0] for r in rows[1]]:
        return False
    values = [np.array([r[1].split(",") for r in part], dtype=float) for part in rows]
    return bool(np.abs(values[0] - values[1]).max() <= 0.002)


if __name__ == "__main__":
    text = generate()
    if "--write" in sys.argv:
        FIXTURE.parent.mkdir(parents=True, exist_ok=True)
        FIXTURE.write_text(text, encoding="utf-8", newline="\n")
    elif not close(FIXTURE.read_text(encoding="utf-8"), text):
        raise SystemExit("Desktop speech feature mismatch")
    else:
        print("Desktop speech features match the Android fixture; generated sound only.")
