"""Validate model-neutral evaluation traces; no inference or event scoring.

Timestamps are integer milliseconds on one externally established timeline.
Windows are half-open. Unspecified time is unknown, never usable by default.
"""

import argparse
import json
import sys
from collections import Counter
from pathlib import Path
from typing import Any

STAGES = frozenset({"detector_output", "accepted_hazard", "audio_dispatch", "delivered_signal"})
STREAMS = frozenset({"vision", "depth", "audio", "output"})
STATES = frozenset({"usable", "unavailable", "unknown"})


def _integer(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def validate_trace(data: object) -> dict[str, Any]:
    """Validate a bounded trace and summarize coverage, without matching events.

    Coverage states and stage entries are supplied observations, not verified
    sensor health. No association or physical delivery is inferred from time.
    """
    if not isinstance(data, dict) or set(data) != {"duration_ms", "evidence", "events", "windows"}:
        raise ValueError("Invalid trace fields")
    duration = data["duration_ms"]
    evidence = data["evidence"]
    events = data["events"]
    windows = data["windows"]
    if not _integer(duration) or not 0 < duration <= 3_600_000:
        raise ValueError("Invalid duration")
    if (
        evidence not in ("synthetic", "measured")
        or not isinstance(events, list)
        or not isinstance(windows, list)
    ):
        raise ValueError("Invalid trace content")
    if len(events) > 10000 or len(windows) > 10000:
        raise ValueError("Trace too large")

    counts: Counter[str] = Counter()
    for event in events:
        if not isinstance(event, dict) or set(event) != {"stage", "t_ms", "source"}:
            raise ValueError("Invalid event")
        stage, t_ms, source = event["stage"], event["t_ms"], event["source"]
        if (
            not isinstance(stage, str)
            or stage not in STAGES
            or not _integer(t_ms)
            or not 0 <= t_ms < duration
        ):
            raise ValueError("Invalid event")
        if evidence == "synthetic":
            if source != "synthetic":
                raise ValueError("Invalid synthetic source")
        elif source != ("external_instrument" if stage == "delivered_signal" else "software"):
            raise ValueError("Invalid measured source")
        counts[stage] += 1

    by_stream: dict[str, list[tuple[int, int, str]]] = {stream: [] for stream in STREAMS}
    for window in windows:
        if not isinstance(window, dict) or set(window) != {"stream", "state", "start_ms", "end_ms"}:
            raise ValueError("Invalid window")
        stream, state = window["stream"], window["state"]
        start, end = window["start_ms"], window["end_ms"]
        if (
            not isinstance(stream, str)
            or stream not in STREAMS
            or not isinstance(state, str)
            or state not in STATES
            or not _integer(start)
            or not _integer(end)
            or not 0 <= start < end <= duration
        ):
            raise ValueError("Invalid window")
        by_stream[stream].append((start, end, state))

    coverage = {}
    for stream, intervals in sorted(by_stream.items()):
        totals = {"usable_ms": 0, "unavailable_ms": 0, "unknown_ms": duration}
        previous_end = 0
        for start, end, state in sorted(intervals):
            if start < previous_end:
                raise ValueError("Overlapping windows")
            previous_end = end
            if state != "unknown":
                totals[f"{state}_ms"] += end - start
                totals["unknown_ms"] -= end - start
        coverage[stream] = totals
    return {
        "schema": "floodlight-evidence-trace-v1",
        "evidence": evidence,
        "duration_ms": duration,
        "stage_counts": {stage: counts[stage] for stage in sorted(STAGES)},
        "coverage": coverage,
        "limitations": [
            "Input observations are not independently verified; no event matching is performed.",
            "A delivered signal is instrument evidence, not proof of perception or audibility.",
            "Synthetic stage entries do not establish a physical signal.",
        ],
    }


def main() -> int:
    """Validate a JSON trace from a file and print a summary without raw records."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("trace", type=Path)
    args = parser.parse_args()
    try:
        if args.trace.stat().st_size > 2_000_000:
            raise ValueError("Trace too large")
        result = validate_trace(json.loads(args.trace.read_text(encoding="utf-8")))
    except (OSError, ValueError, TypeError, UnicodeError):
        print("Invalid or unreadable evidence trace.", file=sys.stderr)
        return 1
    print(json.dumps(result, sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
