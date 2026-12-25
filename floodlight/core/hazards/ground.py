"""Find things standing on the floor from relative inverse depth, without naming them.

A flat floor is a plane in inverse depth, so anything that rises from it is nearer than the
floor predicted at the same place. This gives no distance. No result never means a clear path.
"""

from collections.abc import Sequence
from dataclasses import dataclass

import numpy as np
from numpy.typing import NDArray

from floodlight.core.hazards.terrain import normalize
from floodlight.core.types import Box


@dataclass(frozen=True)
class GroundRules:
    tolerance: float = 0.035
    support: float = 0.3
    slope: float = 0.7
    rise: float = 0.07
    near: float = 0.2
    rows: int = 3
    width: float = 0.06
    widest: float = 0.75
    persist: int = 3
    max_gap_ms: int = 900


def floor_plane(depth: NDArray[np.float32], rules: GroundRules) -> tuple[float, ...] | None:
    """Return (across, down, offset) for the best floor plane, or None when none is plausible.

    Trials use a fixed integer sequence so that every platform picks the same points.
    """
    rows, cols = depth.shape
    top = rows // 2
    count = (rows - top) * cols
    state = 12345
    best, best_plane = 0, None
    ys, xs = np.mgrid[top:rows, 0:cols]
    values = depth[top:].astype(np.float64)
    for _ in range(80):
        points = []
        for _ in range(3):
            state = (state * 1103515245 + 12345) % 2147483648
            place = (state >> 8) % count
            row, col = top + place // cols, place % cols
            points.append((float(col), float(row), float(depth[row, col])))
        plane = _through(points)
        # The floor gets nearer towards the bottom of the picture and is roughly level.
        if plane is None or plane[1] * rows < rules.slope:
            continue
        if abs(plane[0]) * cols > 0.6 * plane[1] * rows:
            continue
        error = values - (plane[0] * xs + plane[1] * ys + plane[2])
        # A floor lies behind the objects on it, so points well below the plane count against it.
        inside = int(np.count_nonzero(np.abs(error) <= rules.tolerance))
        score = inside - 2 * int(np.count_nonzero(error < -2 * rules.tolerance))
        if inside >= rules.support * count and score > best:
            best, best_plane = score, plane
    return best_plane


def _through(points: Sequence[tuple[float, float, float]]) -> tuple[float, float, float] | None:
    (x0, y0, z0), (x1, y1, z1), (x2, y2, z2) = points
    det = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
    if abs(det) < 50:
        return None
    across = ((z1 - z0) * (y2 - y0) - (z2 - z0) * (y1 - y0)) / det
    down = ((x1 - x0) * (z2 - z0) - (x2 - x0) * (z1 - z0)) / det
    return across, down, z0 - across * x0 - down * y0


def standing_objects(
    raw_depth: NDArray[np.float32], boxes: Sequence[Box], rules: GroundRules
) -> list[tuple[float, float]] | None:
    """Return the left and right edge of each unnamed object, or None when no floor is seen."""
    depth = normalize(raw_depth)
    rows, cols = depth.shape
    if rows < 12 or cols < 10:
        return None
    plane = floor_plane(depth, rules)
    if plane is None:
        return None
    ys, xs = np.mgrid[0:rows, 0:cols]
    values = depth.astype(np.float64)
    floor = plane[0] * xs + plane[1] * ys + plane[2]
    # Above the far edge of the floor there is nothing to compare with.
    top = max(rows // 4, int(-plane[2] / plane[1]) - 3)
    raised = (values - floor >= rules.rise) & (values >= rules.near) & (ys >= top)
    solid = np.count_nonzero(raised, axis=0) >= rules.rows
    found = []
    start = None
    for col in range(cols + 1):
        if col < cols and solid[col]:
            start = col if start is None else start
        elif start is not None:
            left, right = start / cols, col / cols
            part = raised[:, start:col]
            first = int(np.argmax(part.any(axis=1)))
            behind = values[max(0, first - 6) : max(1, first - 2), start:col]
            nearness = float(np.median(values[:, start:col][part]))
            open_above = float(np.median(behind)) <= nearness - 0.1
            start = None
            named = sum(max(0.0, min(right, b[2]) - max(left, b[0])) for b in boxes)
            if left >= 0.7 or right <= 0.3 or right - left < rules.width:
                continue
            # A wide shape with nothing visible above it is probably a wall.
            if right - left > rules.widest and not open_above:
                continue
            if named < 0.5 * (right - left):
                found.append((left, right))
    return found


class GroundHazards:
    """Report the largest unnamed object once it persists over several depth pictures."""

    def __init__(self, rules: GroundRules | None = None) -> None:
        self._rules = rules or GroundRules()
        self._streak = 0
        self._last: tuple[int, float] | None = None

    def evaluate(
        self, raw_depth: NDArray[np.float32], boxes: Sequence[Box], t_ms: int
    ) -> tuple[float, float] | None:
        found = standing_objects(raw_depth, boxes, self._rules)
        if not found:
            self._streak, self._last = 0, None
            return None
        left, right = max(found, key=lambda span: span[1] - span[0])
        center = (left + right) / 2
        near = self._last is not None and (
            t_ms - self._last[0] <= self._rules.max_gap_ms and abs(center - self._last[1]) <= 0.2
        )
        self._streak = self._streak + 1 if near else 1
        self._last = t_ms, center
        return (left, right) if self._streak >= self._rules.persist else None
