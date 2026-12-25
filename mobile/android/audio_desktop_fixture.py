#!/usr/bin/env python3
"""Check generated zero-window timestamps against desktop windowing only."""

import sys
import types
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
# Soundfile is unavailable here; windows() uses only NumPy, not SoundFile.
sys.modules["soundfile"] = types.ModuleType("soundfile")
from floodlight.io.audio_source import HOP, SAMPLE_RATE, WINDOW, windows  # noqa: E402

fixture = ROOT / "mobile/android/app/src/main/assets/audio-windows.csv"
rows = [line for line in fixture.read_text().splitlines() if line and not line.startswith("#")]
actual = list(windows([np.zeros(WINDOW + 2 * HOP, dtype=np.float32)]))
assert len(rows) == len(actual) == 3
for index, (row, (end_ms, _)) in enumerate(zip(rows, actual, strict=True)):
    sequence, start, end = map(int, row.split(","))
    assert (sequence, start, end) == (index, index * HOP * 1000 // SAMPLE_RATE, end_ms)
print("Desktop synthetic mono window timestamps passed; no audio model or device used.")
