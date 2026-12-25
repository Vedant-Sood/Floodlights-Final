#!/usr/bin/env python3
"""Compare the bundled golden with the actual desktop merge/freshness logic.

Run from the repository root: uv run --locked python mobile/android/desktop_fixture.py
"""

import sys
from collections import OrderedDict
from dataclasses import dataclass
from pathlib import Path

# Running a script by filename does not put the repo root on sys.path.
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.freshness import Freshness  # noqa: E402
from floodlight.io.replay import merge_replays  # noqa: E402

ASSETS = Path(__file__).resolve().parent / "app/src/main/assets"


@dataclass
class Sample:
    source: str
    t_ms: int
    now_ms: int


def generate(filename="replay.csv"):
    streams = OrderedDict()
    for line in (ASSETS / filename).read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        source, capture, now = line.split(",")
        stream = streams.setdefault(source, [])
        sample = Sample(source, int(capture), int(now))
        if stream and sample.t_ms < stream[-1].t_ms:
            raise ValueError("stream must be sorted")
        stream.append(sample)
    if not streams:
        raise ValueError("empty fixture")
    freshness = {source: Freshness(200) for source in streams}
    return "".join(
        f"{sample.source},{sample.t_ms},{sample.now_ms},"
        f"{'accept' if freshness[sample.source].accept(sample.t_ms, sample.now_ms) else 'reject'}\n"
        for sample in merge_replays(*streams.values())
    )


if __name__ == "__main__":
    for fixture, golden in (
        ("replay.csv", "expected.csv"),
        ("replay-boundaries.csv", "expected-boundaries.csv"),
    ):
        actual = generate(fixture)
        expected = (ASSETS / golden).read_text()
        if actual != expected:
            print(
                f"Desktop fixture mismatch for {fixture}. Actual output:\n" + actual,
                file=sys.stderr,
            )
            sys.exit(1)
        print(f"Desktop fixture parity passed: {fixture} (merge_replays + Freshness).")
