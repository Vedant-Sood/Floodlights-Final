#!/usr/bin/env python3
"""Compare generated box fixtures with the desktop central-occupancy rule only."""

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.hazards.terrain import _occupied  # noqa: E402

fixture = ROOT / "mobile/android/app/src/main/assets/terrain-occupied.csv"
for line in fixture.read_text().splitlines():
    if not line or line.startswith("#"):
        continue
    left, top, right, bottom, y, expected = line.split(",")
    box = tuple(map(float, (left, top, right, bottom)))
    if _occupied([box], float(y)) != (expected == "true"):
        raise SystemExit(f"central occupancy mismatch: {line}")
print("Desktop central-occupancy fixture passed; no terrain classifier was run.")
