"""Score synthetic supplied observations; never initialize a model or device."""

import argparse
import json
import sys
from bisect import bisect_right
from itertools import pairwise
from pathlib import Path
from typing import Any

from pydantic import TypeAdapter

from floodlight.core.types import HazardKind, Severity
from floodlight.event_eval import Dispatch, Label, Measurements, match
from floodlight.evidence_trace import STREAMS, validate_trace


def _int(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _coverage(
    trace: dict[str, Any], required: list[str]
) -> tuple[dict[str, int], list[tuple[int, int, str]]]:
    """Partition half-open required-stream windows; unavailable dominates unknown."""
    duration = trace["duration_ms"]
    windows = [w for w in trace["windows"] if w["stream"] in required]
    boundaries = sorted({0, duration, *(w[k] for w in windows for k in ("start_ms", "end_ms"))})
    totals = {"usable_ms": 0, "unavailable_ms": 0, "unknown_ms": 0}
    segments: list[tuple[int, int, str]] = []
    streams = {
        name: sorted((w for w in windows if w["stream"] == name), key=lambda w: w["start_ms"])
        for name in required
    }
    positions = dict.fromkeys(required, 0)
    for start, end in pairwise(boundaries):
        states = []
        for stream in required:
            intervals = streams[stream]
            position = positions[stream]
            while position < len(intervals) and intervals[position]["end_ms"] <= start:
                position += 1
            positions[stream] = position
            states.append(
                intervals[position]["state"]
                if position < len(intervals) and intervals[position]["start_ms"] <= start
                else "unknown"
            )
        state = (
            "unavailable"
            if "unavailable" in states
            else "unknown"
            if "unknown" in states
            else "usable"
        )
        totals[f"{state}_ms"] += end - start
        segments.append((start, end, state))
    return totals, segments


def evaluate_fixture(data: object) -> dict[str, Any]:
    """Score dispatched synthetic hazards and explicitly linked signal observations.

    Links are supplied event-list indices, never inferred from temporal proximity.
    Inputs and outputs do not establish real-world accuracy or physical delivery.
    """
    if not isinstance(data, dict) or set(data) != {
        "trace",
        "labels",
        "dispatches",
        "delivery_links",
        "required_streams",
    }:
        raise ValueError("Invalid fixture fields")
    trace = data["trace"]
    summary = validate_trace(trace)
    if summary["evidence"] != "synthetic":
        raise ValueError("Synthetic traces required")
    events = trace["events"]
    duration = trace["duration_ms"]
    required = data["required_streams"]
    if (
        not isinstance(required, list)
        or not required
        or any(not isinstance(x, str) or x not in STREAMS for x in required)
        or len(set(required)) != len(required)
    ):
        raise ValueError("Invalid required streams")
    labels = TypeAdapter(list[Label]).validate_python(data["labels"])
    if len(labels) > 1000 or any(
        max(label.t_end_ms, label.closest_ms or 0) > duration for label in labels
    ):
        raise ValueError("Invalid label window")
    metadata = data["dispatches"]
    links = data["delivery_links"]
    if (
        not isinstance(metadata, list)
        or not isinstance(links, list)
        or len(metadata) > 10000
        or len(links) > 10000
    ):
        raise ValueError("Invalid observations")
    dispatches: list[Dispatch] = []
    index_to_position: dict[int, int] = {}
    for item in metadata:
        if not isinstance(item, dict) or set(item) != {
            "event_index",
            "kind",
            "severity",
            "capture_ms",
        }:
            raise ValueError("Invalid dispatch")
        index, capture = item["event_index"], item["capture_ms"]
        if (
            not _int(index)
            or not 0 <= index < len(events)
            or index in index_to_position
            or events[index]["stage"] != "audio_dispatch"
        ):
            raise ValueError("Invalid dispatch reference")
        stamp = events[index]["t_ms"]
        if not _int(capture) or not 0 <= capture <= stamp:
            raise ValueError("Invalid capture time")
        try:
            kind = HazardKind(item["kind"])
            severity = Severity[item["severity"]]
        except (ValueError, KeyError, TypeError) as error:
            raise ValueError("Invalid dispatch type") from error
        if kind == HazardKind.SIGNAL_STATE:
            raise ValueError("Signal state is diagnostic")
        index_to_position[index] = len(dispatches)
        dispatches.append(Dispatch(kind, severity, stamp, capture))
    if set(index_to_position) != {
        i for i, event in enumerate(events) if event["stage"] == "audio_dispatch"
    }:
        raise ValueError("Each dispatch needs metadata")

    linked: dict[int, int] = {}
    used_signals: set[int] = set()
    for link in links:
        if not isinstance(link, dict) or set(link) != {"dispatch_index", "signal_index"}:
            raise ValueError("Invalid delivery link")
        dispatch_index, signal_index = link["dispatch_index"], link["signal_index"]
        if (
            not _int(dispatch_index)
            or not _int(signal_index)
            or dispatch_index not in index_to_position
            or not 0 <= signal_index < len(events)
            or events[signal_index]["stage"] != "delivered_signal"
            or dispatch_index in linked
            or signal_index in used_signals
            or events[signal_index]["t_ms"] < events[dispatch_index]["t_ms"]
        ):
            raise ValueError("Invalid delivery link")
        linked[dispatch_index] = signal_index
        used_signals.add(signal_index)

    measurements = Measurements()
    # Preserve whole-clip one-to-one scoring; the separate negative metric below
    # is available only when the entire synthetic fixture is labelled negative.
    measurements.add(labels, dispatches, duration, degraded=True)
    pairs = match(labels, dispatches)
    coverage, segments = _coverage(trace, required)
    negative = None
    if not labels:
        starts = [segment[0] for segment in segments]
        counts = {"usable": 0, "unavailable": 0, "unknown": 0}
        for dispatch in dispatches:
            if dispatch.severity >= Severity.WARNING:
                state = segments[bisect_right(starts, dispatch.t_ms) - 1][2]
                counts[state] += 1
        usable_ms = coverage["usable_ms"]
        negative = {
            "usable_ms": usable_ms,
            "warning_dispatches_usable": counts["usable"],
            "warning_dispatches_unavailable": counts["unavailable"],
            "warning_dispatches_unknown": counts["unknown"],
            "usable_warning_dispatches_per_minute": (
                counts["usable"] * 60000 / usable_ms if usable_ms else None
            ),
        }
    position_to_index = {position: index for index, position in index_to_position.items()}
    timely = late = missing = 0
    for label_index, position in pairs.items():
        signal_index = linked.get(position_to_index[position])
        if signal_index is None:
            missing += 1
        elif events[signal_index]["t_ms"] <= labels[label_index].t_end_ms:
            timely += 1
        else:
            late += 1
    return {
        "schema": "floodlight-synthetic-fixture-adapter-v1",
        "trace": summary,
        "required_stream_coverage": coverage,
        "dispatch_scores": measurements.report(),
        "synthetic_negative_dispatch_metric": negative,
        "matched_dispatch_links": {
            "signal_by_deadline": timely,
            "signal_after_deadline": late,
            "signal_not_observed": missing,
        },
        "unlinked_signal_observations": sum(
            event["stage"] == "delivered_signal" for event in events
        )
        - len(used_signals),
        "limitations": [
            "Synthetic observations and links are supplied, not verified physical delivery.",
            "The negative metric uses supplied whole-clip negative labels and "
            "coverage at software dispatch time, not independently verified input quality.",
            "An unlinked dispatch is not proof of failed delivery or lack of perception.",
        ],
    }


def main() -> int:
    """Read a bounded synthetic fixture and emit aggregate results only."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixture", type=Path)
    args = parser.parse_args()
    try:
        if args.fixture.stat().st_size > 2_000_000:
            raise ValueError("Fixture too large")
        result = evaluate_fixture(json.loads(args.fixture.read_text(encoding="utf-8")))
    except (OSError, ValueError, TypeError, UnicodeError):
        print("Invalid or unreadable synthetic fixture.", file=sys.stderr)
        return 1
    print(json.dumps(result, sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
