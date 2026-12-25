#!/usr/bin/env python3
"""Compare stationary, single-detection replay with desktop tracker output."""

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.tracker import Tracker  # noqa: E402
from floodlight.core.types import Detection  # noqa: E402

tracker = Tracker()
fixture = ROOT / "mobile/android/app/src/main/assets/tracking-parity.csv"
for line in fixture.read_text().splitlines():
    if not line or line.startswith("#"):
        continue
    timestamp, label, left, top, right, bottom, expected = line.split(",")
    before = set(tracker._tracks)  # fixture verifies creation as well as returned matches
    detections = (
        []
        if label == "X"
        else [Detection(label, 1.0, tuple(map(float, (left, top, right, bottom))))]
    )
    matched = tracker.update(detections, int(timestamp))
    created = sorted(set(tracker._tracks) - before)
    actual = f"M{matched[0][0].track_id}" if matched else (f"N{created[0]}" if created else "-")
    if actual != expected:
        raise SystemExit(f"desktop tracking fixture mismatch: {line}: {actual}")
print("Desktop stationary tracking fixture passed; Kalman parity is not established.")
