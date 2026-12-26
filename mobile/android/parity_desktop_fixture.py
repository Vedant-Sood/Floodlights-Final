#!/usr/bin/env python3
"""Compare desktop tracker, terrain, sound and alert rules with Android on random cases."""

import random
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.arbiter import AlertArbiter  # noqa: E402
from floodlight.core.hazards.audio import AudioHazards  # noqa: E402
from floodlight.core.hazards.ground import GroundHazards  # noqa: E402
from floodlight.core.hazards.terrain import TerrainHazards, TerrainRules  # noqa: E402
from floodlight.core.tracker import Tracker  # noqa: E402
from floodlight.core.types import Announcement, Detection, Severity  # noqa: E402

FOLDER = Path(__file__).parent / "app/src/test/resources/parity"


def tracker() -> str:
    """Drifting, crossing, vanishing and exactly repeated boxes."""
    rng = random.Random(41)
    lines = ["# case|ms|label:x1:y1:x2:y2;...|matched id=detection,...|new ids"]
    for case in range(110):
        rules, t = Tracker(), rng.randrange(1000)
        grid = rng.choice((8, 16, 1000))  # Coarse grids produce exact ties.
        things = [
            [
                rng.choice("ab"),
                *(rng.random() * 0.7, rng.random() * 0.7),
                *(rng.uniform(0.1, 0.4), rng.uniform(0.1, 0.5)),
                *(rng.uniform(-0.6, 0.6), rng.uniform(-0.2, 0.2)),
            ]
            for _ in range(rng.choice((1, 2, 3, 5)))
        ]
        for _ in range(12):
            gap = rng.choice((33, 66, 100, 100, 200, 350, 700, 701))
            t += gap
            found = []
            for thing in things:
                thing[1] += thing[5] * gap / 1000
                thing[2] += thing[6] * gap / 1000
                if rng.random() < 0.15:
                    continue
                x, y, w, h = thing[1:5]
                raw = (x, y, x + w, y + h)
                box = tuple(round(min(1.0, max(0.0, v)) * grid) / grid for v in raw)
                if box[0] < box[2] and box[1] < box[3]:
                    found.append(Detection(thing[0], 0.9, box))
                    if rng.random() < 0.1:
                        found.append(Detection(rng.choice("ab"), 0.8, box))
            rng.shuffle(found)
            before = set(rules._tracks)
            matched = rules.update(found, t)
            ids = ",".join(
                f"{track.track_id}={next(i for i, d in enumerate(found) if d is seen)}"
                for track, seen in matched
            )
            new = ",".join(map(str, sorted(set(rules._tracks) - before)))
            boxes = ";".join(":".join(map(str, (d.label, *d.box_xyxy))) for d in found)
            lines.append(f"{case}|{t}|{boxes}|{ids}|{new}")
    return "\n".join(lines) + "\n"


def plane(rows: int, cols: int, scale: int, seed: int, noise: int, shapes) -> np.ndarray:
    """Whole numbers divided by scale: ramps and rectangles, plus noise from a fixed sequence."""
    values = np.zeros((rows, cols), np.int64)
    for top, bottom, left, right, start, step in shapes:
        for row in range(top, bottom):
            values[row, left:right] = start + step * (row - top)
    state = seed
    for row in range(rows):
        for col in range(cols):
            state = (state * 1103515245 + 12345) % 2147483648
            values[row, col] += (state >> 8) % noise
    return values.astype(np.float32) / np.float32(scale)


def scene(rng: random.Random, rows: int, cols: int, scale: int):
    """A floor with a step, stairs, or things in the middle, at the side or at head height."""
    unit = scale // 10
    half, middle = rows // 2, (cols * 2 // 5, cols * 3 // 5)
    shapes = [(0, rows, 0, cols, 0, 0), (half, rows, 0, cols, 0, scale // rows)]
    kind = rng.choice(
        ("floor", "drop", "up", "down", "down", "head", "middle", "middle", "both", "mixed")
    )
    if kind in ("up", "down", "mixed"):
        depth, gap = rng.choice((2, 3, 4)), rng.randrange(2, max(3, rows // 9))
        top = half + rng.randrange(0, 3)
        for step in range(rng.choice((3, 4, 5))):
            level = (depth * unit) * (step + 1)
            level = level if kind != "down" else 12 * unit - level
            stop = min(rows, top + gap)
            shapes.append((top, rows, 0, cols, max(0, level), 0))
            top = stop + rng.choice((0, 0, 0, 1))
            if top >= rows:
                break
    if kind in ("drop", "mixed"):
        edge = rng.randrange(half, rows - 1)
        shapes.append((edge - rng.randrange(1, 5), edge, 0, cols, rng.randrange(1, 9) * unit, 0))
        shapes.append((edge, rows, 0, cols, 0, 0))
    if kind in ("head", "both", "mixed"):
        shapes.append((0, rows // 3, *middle, rng.randrange(5, 11) * unit, 0))
    if kind in ("middle", "both"):
        left = max(0, middle[0] + rng.randrange(-3, 4))
        shapes.append((rng.randrange(rows // 3, half + 2), rows * 3 // 4, left, middle[1], 0, 0))
        shapes[-1] = (*shapes[-1][:4], rng.randrange(5, 11) * unit, 0)
    if rng.random() < 0.15:
        shapes.append((0, rows, 0, cols // 4, rng.randrange(1, 11) * unit, 0))
    return shapes


def terrain() -> str:
    rng = random.Random(42)
    # The desktop app allows one dropped result at its throttled depth rate.
    rules = TerrainRules(max_gap_ms=1000)
    lines = [
        "# case|rows|cols|scale|ms|seed|noise|top:bottom:left:right:start:step;...|boxes|"
        "terrain|floor object"
    ]
    for case in range(190):
        rows, cols = rng.choice(((54, 96), (54, 96), (54, 96), (12, 10), (31, 47), (96, 54)))
        scale = rng.choice((100, 1000, 1000, 960))
        noise = rng.choice((1, 1, max(1, scale // 60)))
        engine, ground, t = TerrainHazards(rules), GroundHazards(), rng.randrange(1000)
        shapes = scene(rng, rows, cols, scale)
        boxes = []
        if rng.random() < 0.35:
            boxes = [tuple(rng.choice(((0.4, 0.2, 0.6, 0.7), (0.3, 0.55, 0.5, 0.65))))]
            if rng.random() < 0.4:
                boxes = [(0.59, 0.1, 0.9, 0.9), (0.1, 0.1, 0.41, 0.9)]
        for _ in range(5):
            if rng.random() < 0.12:
                shapes = scene(rng, rows, cols, scale)
            t += rng.choice((200, 400, 400, 750, 751, 900, 1000, 1001))
            seed = rng.randrange(1, 1 << 30)
            raw = plane(rows, cols, scale, seed, noise, shapes)
            found = ",".join(h.kind.value for h in engine.evaluate(raw, boxes, t))
            span = ground.evaluate(raw, boxes, t)
            thing = "-" if span is None else f"{span[0]:.6f}:{span[1]:.6f}"
            drawn = ";".join(":".join(map(str, s)) for s in shapes)
            named = ";".join(":".join(map(str, b)) for b in boxes)
            row = (case, rows, cols, scale, t, seed, noise, drawn, named, found or "-", thing)
            lines.append("|".join(map(str, row)))
    return "\n".join(lines) + "\n"


SOUNDS = (
    "Vehicle horn, car horn, honking",
    "Car alarm",
    "Siren",
    "Fire engine, fire truck (siren)",
)
SOUNDS += ("Smoke detector, smoke alarm", "Buzzer", "Shout", "Screaming", "Glass", "Shatter")
SOUNDS += ("Engine", "Motor vehicle (road)", "Speech", "Truck", "Heavy engine (low frequency)")


def sound() -> str:
    rng = random.Random(43)
    lines = ["# case|window end ms, or reset|label=score;...|constant sample value|kind:score,..."]
    for case in range(105):
        engine, t = AudioHazards(0.35), 2000
        likely = rng.sample(SOUNDS, 3)
        level = rng.choice((0.001, 0.01))
        for _ in range(14):
            if rng.random() < 0.05:
                engine.reset()
                lines.append(f"{case}|reset|||")
            t += rng.choice((480, 480, 480, 480, 480, 960, 1000, 1001))
            labels = [
                (name, rng.choice((0.0, 0.2, 0.34, 0.35, 0.36, 0.5, 0.79, 0.8, 0.95)))
                for name in likely + rng.sample(SOUNDS, 2)
            ]
            level = min(0.9, level * rng.choice((1, 1, 1.2, 1.5, 2, 0.6)))
            pcm = np.full(15360, level, np.float32)
            found = engine.evaluate(labels, pcm, t)
            heard = ",".join(f"{h.kind.value}:{h.confidence}" for h in found)
            scores = ";".join(f"{name}={score}" for name, score in labels)
            lines.append(f"{case}|{t}|{scores}|{pcm[0]!s}|{heard}")
    return "\n".join(lines) + "\n"


def alerts() -> str:
    """Hazard alerts, where only critical ones interrupt, against one running arbiter."""
    rng = random.Random(44)
    lines = ["# submit|ms|key|severity|expires|distance, cancel|prefix or pop|ms|playing|expected"]
    for case in range(60):
        rules, t = AlertArbiter(), 0
        keys = [f"{case}:{name}" for name in ("a", "b", "c", "d")]
        lines.append("new")
        for number in range(60):
            t += rng.choice((0, 1, 40, 100, 100, 400, 1000, 2000))
            action = rng.random()
            if action < 0.55:
                severity = rng.choice((*Severity, Severity.WARNING))
                distance = rng.choice((None, None, 8.0, 4.0, 2.0, 1.9, 0.0))
                expires = t + rng.choice((0, 1, 600, 1500, 3000, 3000))
                stamp = max(0, t - rng.choice((0, 0, 100, 300)))
                key = rng.choice(keys)
                notice = Announcement(
                    str(number), severity, None, None, key, severity == Severity.CRITICAL, expires
                )
                rules.submit(notice, stamp, distance)
                shown = "-" if distance is None else distance
                row = ("submit", stamp, key, number, severity.name, expires, shown)
                lines.append("|".join(map(str, row)))
            elif action < 0.6:
                prefix = rng.choice(keys)
                rules.cancel_prefix(prefix)
                lines.append(f"cancel|{prefix}")
            else:
                playing = rng.choice((None, None, *Severity))
                out = rules.pop(t, playing)
                name = "-" if playing is None else playing.name
                lines.append(f"pop|{t}|{name}|{out.text if out else '-'}")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    for make in (tracker, terrain, sound, alerts):
        text, path = make(), FOLDER / f"desktop-{make.__name__}.csv"
        if "--write" in sys.argv:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8", newline="\n")
        elif path.read_text(encoding="utf-8") != text:
            raise SystemExit(f"Desktop {make.__name__} fixture mismatch")
    print("Desktop rules match the Android fixtures on generated cases; no model was run.")
