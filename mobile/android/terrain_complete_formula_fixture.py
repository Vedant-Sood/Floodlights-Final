#!/usr/bin/env python3
"""Generated independent rational fixtures for desktop terrain candidate equations."""

import sys
from fractions import Fraction as F
from itertools import pairwise
from pathlib import Path

rows, cols = 60, 100
kinds = [
    "flat",
    "wall",
    "drop",
    "stairs_up",
    "stairs_down",
    "head",
    "blob",
    "head_blob",
    "head_stairs",
    "two_edges",
    "irregular",
]
cases = [(k, "none") for k in kinds] + [
    ("head_blob", "head"),
    ("head_blob", "middle"),
    ("head_blob", "both"),
    ("head", "head"),
]


def plane(kind):
    a = [[F("0.1") for _ in range(cols)] for _ in range(rows)]

    def fill(y0, y1, value, x0=0, x1=cols):
        for y in range(y0, y1):
            for x in range(x0, x1):
                a[y][x] = F(value)

    if kind == "wall":
        fill(0, rows, "0.3")
    if kind == "drop":
        fill(30, 44, "0.75")
    if kind == "stairs_up":
        fill(35, 42, "0.33")
        fill(42, 49, "0.62")
        fill(49, 60, "0.99")
    if kind in ("stairs_down", "head_stairs"):
        fill(0, 35, "0.99")
        fill(35, 42, "0.62")
        fill(42, 49, "0.33")
        if kind == "head_stairs":
            fill(0, 30, "0.1")
    if kind in ("head", "head_blob", "head_stairs"):
        fill(7, 20, "0.99", 39, 61)
    if kind in ("blob", "head_blob"):
        fill(31, 43, "0.99", 39, 61)
    if kind == "two_edges":
        fill(35, 42, "0.5")
        fill(42, 60, "0.99")
    if kind == "irregular":
        fill(34, 37, "0.35")
        fill(37, 49, "0.65")
        fill(49, 60, "0.99")
    return a


def median(a):
    a = sorted(a)
    m = len(a) // 2
    return a[m] if len(a) % 2 else (a[m - 1] + a[m]) / 2


def candidates(a, cover):
    values = sorted(x for line in a for x in line)

    def quantile(p):
        x = (len(values) - 1) * p
        i = x.numerator // x.denominator
        return values[i] + (values[min(i + 1, len(values) - 1)] - values[i]) * (x - i)

    lo, hi = quantile(F(2, 100)), quantile(F(98, 100))
    if hi - lo <= F(1, 100000):
        return "UNUSABLE"
    a = [[max(F(0), min(F(1), (x - lo) / (hi - lo))) for x in line] for line in a]
    pos = {1: [], -1: []}
    drops = []
    for row in range(rows // 2, rows - 1):
        y = F(row + 1, rows)
        depth = (y - F("0.48")) / F("0.52")
        width = F("0.2") + F("0.3") * depth
        col = [
            x
            for x in range(cols)
            if 0 <= depth <= 1 and abs(F(2 * x + 1, 2 * cols) - F("0.5")) <= width / 2
        ]
        if not col:
            continue
        diff = [a[row + 1][x] - a[row][x] for x in col]
        rising = F(sum(x >= F("0.2") for x in diff), len(diff))
        falling = F(sum(x <= -F("0.2") for x in diff), len(diff))
        if max(rising, falling) >= F("0.3"):
            pos[1 if rising >= falling else -1].append(row)
        if row >= 2 * rows // 3 and falling >= F("0.3"):
            drops.append(row)

    def regular(points):
        gaps = [b - a for a, b in pairwise(points)]
        return len(gaps) >= 2 and min(gaps) >= 2 and max(gaps) <= F(3, 2) * min(gaps)

    result = set()
    if regular(pos[1]):
        result.add("STAIRS_UP")
    if regular(pos[-1]):
        result.add("STAIRS_DOWN")
    left, right = round(cols * 0.4), round(cols * 0.6)

    def region(y0, y1, columns):
        return [a[y][x] for y in range(y0, y1) for x in columns]

    floor = median(region(rows * 3 // 4, rows, range(left, right)))
    side = list(range(cols // 4)) + list(range(cols + (-cols // 4), cols))

    def band(y0, y1):
        c = region(y0, y1, range(left, right))
        s = region(y0, y1, side)
        return (
            F(sum(x >= F(".82") for x in c), len(c)) >= F(".3")
            and median(c) >= floor + F(".2")
            and median(c) >= median(s) + F(".2")
        )

    local = band(rows // 2, rows * 3 // 4) and cover not in ("middle", "both")
    head = band(max(1, rows // 9), rows // 3) and cover not in ("head", "both")
    if drops and "STAIRS_DOWN" not in result and not local:
        result.add("DROP_OFF")
    if head:
        result.add("HEAD_HEIGHT")
    if local and not result:
        result.add("OBSTACLE")
    return "|".join(sorted(result)) or "INDETERMINATE"


lines = ["# generated plane,synthetic cover,expected candidate set"]
for kind, cover in cases:
    lines.append(f"{kind},{cover},{candidates(plane(kind), cover)}")
text = "\n".join(lines) + "\n"
path = Path(__file__).parent / "app/src/test/resources/terrain/complete-formula.csv"
if "--write" in sys.argv:
    path.write_text(text)
else:
    assert path.read_text() == text, "formula fixture differs"
print(f"{len(cases)} synthetic rational terrain candidate cases verified")
