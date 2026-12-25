#!/usr/bin/env python3
"""Compare desktop vision rules and phrases with the Android fixture on generated tracks."""

import random
import sys
from pathlib import Path

import numpy as np
import yaml

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.hazards.vision import VisionHazards, VisionRules  # noqa: E402
from floodlight.core.phrasing import Phraser  # noqa: E402
from floodlight.core.types import Detection, Frame, Track  # noqa: E402
from floodlight.messages import messages  # noqa: E402

FIXTURE = Path(__file__).parent / "app/src/test/resources/hazards/desktop-vision-rules.csv"
HEIGHTS = yaml.safe_load((ROOT / "floodlight/core/data/object_sizes.yaml").read_text())
LABELS = [*HEIGHTS, "backpack", "traffic light", "dining table", "couch", "refrigerator", "cat"]
SIZES = ((640, 360), (640, 480), (360, 640))


def track(rng: random.Random):
    """Invent a box that grows, shrinks or drifts over a few frames."""
    x, bottom = rng.gauss(0.5, 0.15), rng.uniform(0.5, 1.0)
    height, aspect = rng.uniform(0.05, 0.6), rng.uniform(0.4, 1.8)
    growth, drift = rng.choice((0, 0, 0.01, 0.03, 0.08, -0.02)), rng.choice((0, 0, 0.01, -0.03))
    gap, t = rng.choice((66, 100, 200, 400)), rng.randrange(10000)
    count = rng.choice((1, 3, 4, 5, 5, 8))
    if rng.random() < 0.35:  # A direct approach, which random boxes rarely produce.
        x, bottom, height = rng.gauss(0.5, 0.03), rng.uniform(0.6, 0.8), rng.uniform(0.15, 0.35)
        growth, drift, gap, count = rng.uniform(0.02, 0.12), 0, rng.choice((66, 100, 150)), 6
    history = []
    for _ in range(count):
        half = height * aspect / 2
        box = (x - half, bottom - height, x + half, bottom)
        box = tuple(round(min(1.0, max(0.0, v)), 5) for v in box)
        if box[2] - box[0] < 0.01 or box[3] - box[1] < 0.01:
            break
        history.append((t, box))
        t, x = t + gap, x + drift
        height *= 1 + growth
        bottom += height * growth / 3
    return history


def generate() -> str:
    rng = random.Random(20)
    rules, phraser = VisionHazards(VisionRules(), HEIGHTS), Phraser(messages())
    lines = [
        "# track|label|width|height|stable|t:x1:y1:x2:y2;...|"
        "kind|severity|bearing|distance|ttc|detail|phrase|dedupe|expires_ms"
    ]
    for number in range(900):
        label = LABELS[number % len(LABELS)]
        (width, height), stable = rng.choice(SIZES), rng.random() < 0.8
        history = track(rng)
        if not history:
            continue
        t_ms, box = history[-1]
        frame = Frame(t_ms, np.zeros((height, width, 3), np.uint8), "fixture")
        pair = Track(number, label, box, history), Detection(label, 0.8, box)
        found = rules.evaluate(frame, [pair], camera_stable=stable)
        samples = ";".join(":".join(map(str, (t, *b))) for t, b in history)
        row = [number, label, width, height, int(stable), samples]
        if found:
            hazard = found[0]
            spoken = phraser.announcement(hazard)
            values = (hazard.bearing_deg, hazard.distance_m, hazard.ttc_s)
            row += [hazard.kind, hazard.severity.name]
            row += ["-" if v is None else f"{v:.9g}" for v in values]
            row += [hazard.detail or "-", spoken.text, spoken.dedupe_key, spoken.expires_ms]
        else:
            row.append("none")
        lines.append("|".join(map(str, row)))
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    text = generate()
    if "--write" in sys.argv:
        FIXTURE.write_text(text)
    elif FIXTURE.read_text() != text:
        raise SystemExit("Desktop vision rule fixture mismatch")
    else:
        print("Desktop vision rules and phrases match the Android fixture; no model was run.")
