#!/usr/bin/env python3
"""Compare a narrow synthetic replay contract with desktop freshness and arbiter."""

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.arbiter import AlertArbiter  # noqa: E402
from floodlight.core.freshness import Freshness  # noqa: E402
from floodlight.core.types import Announcement, Severity  # noqa: E402

ASSETS = ROOT / "mobile/android/app/src/main/assets"


def generate():
    arbiter = AlertArbiter()
    freshness = Freshness(200)
    pending = {}
    state = "UNAVAILABLE"
    generation = 0
    lines = []
    for row in (ASSETS / "decision-replay.csv").read_text().splitlines():
        if not row or row.startswith("#"):
            continue
        fields = row.split(",")
        operation, now = fields[0], int(fields[1])
        if operation == "R":
            generation += 1
            state = "UNAVAILABLE"
            arbiter, freshness, pending = AlertArbiter(), Freshness(200), {}
            lines.append(f"R,{generation},{state}\n")
        elif operation == "S":
            state = fields[2]
            lines.append(f"S,ACCEPTED,{state}\n")
        elif operation == "D":
            capture, key, severity, expiry = int(fields[2]), fields[3], fields[4], int(fields[5])
            if not 0 <= now - capture <= 200:
                outcome, state = "STALE", "UNCERTAIN"
            elif freshness.last_capture_ms is not None and capture <= freshness.last_capture_ms:
                outcome, state = "OUT_OF_ORDER", "UNCERTAIN"
            elif expiry <= now:
                outcome, state = "EXPIRED", "UNCERTAIN"
            else:
                assert freshness.accept(capture, now)
                notice = Announcement(
                    key,
                    Severity[severity],
                    None,
                    None,
                    key,
                    fields[6] == "true",
                    expiry,
                    capture_ms=capture,
                )
                arbiter.submit(notice, now)
                pending[key] = (capture, expiry)
                outcome, state = "ACCEPTED", "OBSERVED"
            lines.append(f"D,{outcome},{state}\n")
        elif operation == "P":
            for key, (capture, expiry) in list(pending.items()):
                if expiry <= now or not 0 <= now - capture <= 200:
                    arbiter.cancel(key)
                    del pending[key]
            if (
                state == "OBSERVED"
                and freshness.last_capture_ms is not None
                and not 0 <= now - freshness.last_capture_ms <= 200
            ):
                state = "UNCERTAIN"
            playing = None if fields[2] == "-" else Severity[fields[2]]
            notice = arbiter.pop(now, playing)
            key = "-" if notice is None else notice.dedupe_key
            if notice is not None:
                pending.pop(key, None)
            lines.append(f"P,{key},{state}\n")
        else:
            raise ValueError("invalid fixture")
    return "".join(lines)


if __name__ == "__main__":
    actual = generate()
    expected = (ASSETS / "decision-expected.csv").read_text()
    if actual != expected:
        print(actual, file=sys.stderr)
        raise SystemExit("Desktop decision fixture mismatch")
    print("Desktop decision fixture parity passed (Freshness + AlertArbiter subset).")
