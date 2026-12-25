#!/usr/bin/env python3
"""Compare desktop route guidance with the Android fixture on made-up routes near 0,0."""

import random
import sys
from itertools import pairwise
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.guidance import Guidance  # noqa: E402
from floodlight.core.types import Fix  # noqa: E402
from floodlight.io.location import route_from_points  # noqa: E402

FIXTURE = Path(__file__).parent / "app/src/test/resources/location/desktop-guidance.csv"
ACTIONS = ("left", "right", "straight", "turn", "crossing")


def generate() -> str:
    rng = random.Random(20261225)
    lines = ["# route|lat:lon:action;..  then  fix|lat|lon|accuracy|heading|time|now|cue|next"]
    for _ in range(12):
        lat = lon = 0.0
        points = [(0.0, 0.0)]
        for _ in range(rng.randint(2, 6)):
            lat = round(lat + rng.uniform(-6e-4, 6e-4), 6)
            lon = round(lon + rng.uniform(2e-4, 8e-4), 6)
            points.append((lat, lon))
        middle = range(1, len(points) - 1)
        actions = {i: rng.choice(ACTIONS) for i in middle if rng.random() < 0.7}
        shown = [f"{a}:{b}:{actions.get(i, '')}" for i, (a, b) in enumerate(points)]
        lines.append("route|" + ";".join(shown))
        guide = Guidance(route_from_points(points, actions))
        now = 1000
        for (a, b), (c, d) in pairwise(points):
            for part in range(8):
                now += rng.choice((900, 1000, 2500, 6000))
                away = rng.choice((0, 0, 0, 0, 0, 4e-4))
                at = (a + (c - a) * part / 8 + away, b + (d - b) * part / 8)
                at = (round(at[0], 7), round(at[1], 7))
                accuracy = rng.choice((3.0, 5.0, 5.0, 12.0, 45.0))
                heading = rng.choice((None, None, 0.0, 90.0, 200.0))
                taken = now - rng.choice((0, 0, 400, 5500))
                said = guide.update(Fix(*at, accuracy, heading, taken), now)
                row = (*at, accuracy, "" if heading is None else heading, taken, now)
                lines.append("|".join(["fix", *map(str, row), *(said or [""]), guide.next]))
        said = guide.update(Fix(*points[-1], 5.0, None, now + 1000), now + 1000)
        row = (*points[-1], 5.0, "", now + 1000, now + 1000)
        lines.append("|".join(["fix", *map(str, row), *(said or [""]), guide.next]))
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    text = generate()
    if "--write" in sys.argv:
        FIXTURE.write_text(text, encoding="utf-8", newline="\n")
    elif FIXTURE.read_text(encoding="utf-8") != text:
        raise SystemExit("Desktop guidance fixture mismatch")
    else:
        print("Desktop route guidance matches the Android fixture; made-up routes only.")
