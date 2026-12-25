#!/usr/bin/env python3
"""Compare the desktop floor-object rule with the Android fixture on generated depth planes."""

import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.hazards.ground import GroundRules, standing_objects  # noqa: E402

FIXTURE = Path(__file__).parent / "app/src/test/resources/terrain/desktop-ground-objects.csv"
ROWS, COLS = 54, 96
# name, horizon row, shapes as (left, right, top, bottom, nearness), named boxes
CASES = [
    ("empty", 20, [], []),
    ("stool", 20, [(38, 58, 28, 46, 800)], []),
    ("named", 20, [(38, 58, 28, 46, 800)], [(0.36, 0.4, 0.64, 0.9)]),
    ("side", 20, [(84, 94, 28, 46, 800)], []),
    ("table", 20, [(8, 90, 26, 32, 700), (8, 12, 32, 46, 750), (86, 90, 32, 46, 750)], []),
    ("wall", 34, [(0, 96, 0, 40, 600)], []),
    ("two", 20, [(34, 44, 28, 40, 700), (60, 76, 26, 44, 760)], []),
    ("thin", 20, [(47, 50, 10, 46, 800)], []),
    ("far", 20, [(40, 56, 21, 24, 150)], []),
    ("no floor", 53, [], []),
]


def plane(horizon: int, shapes: list[tuple[int, ...]], seed: int) -> np.ndarray:
    """Thousandths of inverse depth: a floor, flat shapes and small integer noise."""
    values = np.zeros((ROWS, COLS), np.int64)
    for row in range(horizon, ROWS):
        values[row] = 1000 * (row - horizon) // (ROWS - horizon)
    for left, right, top, bottom, near in shapes:
        values[top:bottom, left:right] = np.maximum(values[top:bottom, left:right], near)
    state = seed
    for row in range(ROWS):
        for col in range(COLS):
            state = (state * 1103515245 + 12345) % 2147483648
            values[row, col] += (state >> 8) % 13
    return values


def generate() -> str:
    lines = ["# name|boxes|spans|thousandths of inverse depth, 54 rows of 96"]
    for number, (name, horizon, shapes, boxes) in enumerate(CASES):
        values = plane(horizon, shapes, number + 1)
        found = standing_objects(values.astype(np.float32) / 1000, boxes, GroundRules())
        spans = "none" if found is None else ";".join(f"{a:.6f}:{b:.6f}" for a, b in found)
        named = ";".join(":".join(map(str, box)) for box in boxes)
        lines.append("|".join([name, named, spans, " ".join(map(str, values.ravel()))]))
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    text = generate()
    if "--write" in sys.argv:
        FIXTURE.parent.mkdir(parents=True, exist_ok=True)
        FIXTURE.write_text(text, encoding="utf-8", newline="\n")
    elif FIXTURE.read_text(encoding="utf-8") != text:
        raise SystemExit("Desktop floor-object fixture mismatch")
    else:
        print("Desktop floor-object rule matches the Android fixture; no model was run.")
