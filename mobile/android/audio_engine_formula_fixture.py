#!/usr/bin/env python3
"""Generate supplied-dB engine fixtures from desktop score/history equations; stdlib only."""

import sys
from collections import deque
from pathlib import Path

cases = {
    "rise_above": [
        (960, 0.7, -40),
        (1460, 0.7, -40),
        (1960, 0.7, -40),
        (2460, 0.7, -40),
        (2860, 0.7, -33.999),
    ],
    "equal_six": [
        (960, 0.7, -40),
        (1460, 0.7, -40),
        (1960, 0.7, -40),
        (2460, 0.7, -40),
        (2860, 0.7, -34),
    ],
    "before_1900": [
        (960, 0.7, -40),
        (1460, 0.7, -40),
        (1960, 0.7, -40),
        (2459, 0.7, -40),
        (2859, 0.7, -20),
    ],
    "newer_baseline": [
        (960, 0.7, -60),
        (1460, 0.7, -40),
        (1960, 0.7, -40),
        (2460, 0.7, -40),
        (2960, 0.7, -40),
        (3460, 0.7, -34),
    ],
    "gap_reset": [(960, 0.7, -40), (1961, 0.7, -40), (2960, 0.7, -20)],
    "bounded": [(960 + i * 200, 0.7, -100 if i == 0 else 0) for i in range(16)],
    "current_required": [
        (960, 0.7, -40),
        (1460, 0.7, -40),
        (1960, 0.7, -40),
        (2460, 0.7, -40),
        (2860, 0, -20),
    ],
}
lines = ["# group,sequence,end_ms,score,loudness_db,engine_event"]
for group, steps in cases.items():
    history = deque(maxlen=8)
    for seq, (end, score, db) in enumerate(steps):
        if history and end - history[-1][0] > 1000:
            history.clear()
        history.append((end, score, db))
        recent = list(history)[-3:]
        qualifying = [s for _, s, _ in recent if s > 0 and s >= 0.5]
        past = next((v for t, _, v in reversed(history) if end - t >= 1900), None)
        event = (
            score > 0
            and score >= 0.5
            and len(qualifying) >= 2
            and past is not None
            and db - past > 6
        )
        lines.append(f"{group},{seq},{end},{score},{db},{str(event).lower()}")
text = "\n".join(lines) + "\n"
fixture = Path(__file__).parent / "app/src/test/resources/audio-events/desktop-engine-formula.csv"
if "--write" in sys.argv:
    fixture.write_text(text)
else:
    assert fixture.read_text() == text, "fixture differs from documented engine rule"
print(f"{len(lines) - 1} synthetic engine summary steps verified")
