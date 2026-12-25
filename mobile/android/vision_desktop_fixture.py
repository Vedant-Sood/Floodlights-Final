#!/usr/bin/env python3
"""Check the generated bearing fixture against the pure desktop geometry function."""

import math
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.geometry import bearing  # noqa: E402

fixture = ROOT / "mobile/android/app/src/main/assets/vision-bearing.csv"
for line in fixture.read_text().splitlines():
    if not line or line.startswith("#"):
        continue
    x, fov, expected = map(float, line.split(","))
    if not math.isclose(bearing(x, fov), expected, abs_tol=1e-10):
        raise SystemExit(f"bearing fixture mismatch: {line}")
print("Desktop bearing fixture passed (pure geometry only).")
