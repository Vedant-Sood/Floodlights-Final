#!/usr/bin/env python3
"""Independent rational fixtures for desktop normalized localized predicate only.

Mirrors the 2/98 linear percentile, slices, median, near share, and overlap
expressions in core/hazards/terrain.py. Does not run NumPy or desktop runtime.
"""

import sys
from fractions import Fraction as F
from pathlib import Path

cases = [
    ("middle", 60, 100, False),
    ("middle", 60, 100, True),
    ("middle", 61, 101, False),
    ("flat", 60, 100, False),
    ("side_high", 60, 100, False),
    ("floor_high", 60, 100, False),
    ("weak", 60, 100, False),
    ("middle", 12, 10, False),
]


def plane(kind, rows, cols):
    a = [[F("0.1") for _ in range(cols)] for _ in range(rows)]
    left, right = round(cols * 0.4), round(cols * 0.6)
    for y in range(rows // 2, rows * 3 // 4):
        for x in range(left, right):
            if kind != "flat" and (kind != "weak" or x == left):
                a[y][x] = F("0.9")
        if kind == "side_high":
            for x in list(range(cols // 4)) + list(range(cols + (-cols // 4), cols)):
                a[y][x] = F("0.9")
    if kind == "floor_high":
        for y in range(rows * 3 // 4, rows):
            for x in range(left, right):
                a[y][x] = F("0.9")
    return a


def median(a):
    a = sorted(a)
    m = len(a) // 2
    return a[m] if len(a) % 2 else (a[m - 1] + a[m]) / 2


def evaluate(a, occupied):
    rows, cols = len(a), len(a[0])
    values = sorted(v for row in a for v in row)

    def percentile(p):
        x = (len(values) - 1) * p
        lo = x.numerator // x.denominator
        return values[lo] + (values[min(lo + 1, len(values) - 1)] - values[lo]) * (x - lo)

    far, near = percentile(F(2, 100)), percentile(F(98, 100))
    if near - far <= F(1, 100000):
        return "UNUSABLE"
    a = [[max(F(0), min(F(1), (v - far) / (near - far))) for v in row] for row in a]
    left, right = round(cols * 0.4), round(cols * 0.6)
    start, end = rows // 2, rows * 3 // 4
    mid = [a[y][x] for y in range(start, end) for x in range(left, right)]
    floor = [a[y][x] for y in range(rows * 3 // 4, rows) for x in range(left, right)]
    sides = [
        a[y][x]
        for y in range(start, end)
        for x in list(range(cols // 4)) + list(range(cols + (-cols // 4), cols))
    ]
    pred = (
        F(sum(v >= F("0.82") for v in mid), len(mid)) >= F("0.3")
        and median(mid) >= median(floor) + F("0.2")
        and median(mid) >= median(sides) + F("0.2")
    )
    return ("OCCLUDED" if occupied else "CANDIDATE_PENDING") if pred else "INDETERMINATE"


lines = ["# kind,rows,columns,occupied,expected"]
for kind, rows, cols, occupied in cases:
    result = evaluate(plane(kind, rows, cols), occupied)
    lines.append(f"{kind},{rows},{cols},{str(occupied).lower()},{result}")
text = "\n".join(lines) + "\n"
fixture = Path(__file__).parent / "app/src/test/resources/terrain/localized-formula.csv"
if "--write" in sys.argv:
    fixture.parent.mkdir(parents=True, exist_ok=True)
    fixture.write_text(text)
else:
    assert fixture.read_text() == text, "localized fixture differs from rational formula"
print(f"{len(cases)} synthetic rational terrain cases verified")
