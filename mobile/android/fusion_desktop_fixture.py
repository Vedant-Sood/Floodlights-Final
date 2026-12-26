#!/usr/bin/env python3
"""Compare the desktop sound and vision fusion rule with the Android fixture on generated hazards."""

import random
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.fusion import fuse  # noqa: E402
from floodlight.core.types import Hazard, HazardKind, Severity  # noqa: E402

FIXTURE = Path(__file__).parent / "app/src/test/resources/parity/desktop-fusion.csv"
VISION = ("vehicle_near", "vehicle_approaching", "person_collision", "animal", "obstacle")
SOUND = ("horn", "engine_intensifying", "siren", "alarm", "shout", "glass_break")


def generate() -> str:
    rng = random.Random(31)
    lines = [
        "# kind|severity|bearing|ttc|plausible|sound:bearing:ms after vision;...|severity|source"
    ]
    for _ in range(2000):
        kind = rng.choice(VISION[: rng.choice((2, 2, 2, 5))])
        severity = rng.choice((Severity.WARNING, Severity.WARNING, Severity.CRITICAL))
        # Whole and quarter degrees reach the 25 degree limit exactly, also across 180 degrees.
        bearing = rng.choice((0.0, 10.0, -35.0, 170.0, -170.0, rng.randrange(-720, 720) / 4))
        ttc = rng.choice((None, 2.0, 2.0, 4.5))
        plausible = rng.choice((0, 1, 1, 1, 1, 2))
        cues = []
        for _ in range(rng.choice((0, 1, 1, 1, 2, 4))):
            near = rng.choice((-25.25, -25, 0, 10, 25, 25.25, 180, 335, 360, -340))
            direction = rng.choice((None, bearing + near, bearing + near, bearing + near))
            sound = rng.choice(SOUND[: rng.choice((2, 2, 6))])
            cues.append((sound, direction, rng.choice((-751, -750, -200, 0, 0, 300, 750, 751))))
        vision = Hazard(HazardKind(kind), severity, bearing, None, ttc, 0.8, "vision", 7, 5000)
        audio = [
            Hazard(HazardKind(k), Severity.WARNING, b, None, None, 0.9, "audio", None, 5000 + t)
            for k, b, t in cues
        ]
        out = fuse(vision, audio, plausible_tracks=plausible)
        heard = ";".join(f"{k}:{'-' if b is None else b}:{t}" for k, b, t in cues)
        row = (kind, severity.name, bearing, "-" if ttc is None else ttc, plausible, heard)
        lines.append("|".join(map(str, (*row, out.severity.name, out.source))))
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    text = generate()
    if "--write" in sys.argv:
        FIXTURE.parent.mkdir(parents=True, exist_ok=True)
        FIXTURE.write_text(text, encoding="utf-8", newline="\n")
    elif FIXTURE.read_text(encoding="utf-8") != text:
        raise SystemExit("Desktop fusion fixture mismatch")
    else:
        print("Desktop fusion matches the Android fixture on generated hazards; no model was run.")
