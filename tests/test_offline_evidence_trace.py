"""Model-free evidence interface and command entry point checks."""

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from floodlight.evidence_trace import validate_trace


def trace():
    return {
        "duration_ms": 1000,
        "evidence": "synthetic",
        "events": [
            {"stage": stage, "t_ms": t, "source": "synthetic"}
            for t, stage in enumerate(
                ("detector_output", "accepted_hazard", "audio_dispatch", "delivered_signal")
            )
        ],
        "windows": [
            {"stream": "vision", "state": "usable", "start_ms": 100, "end_ms": 400},
            {"stream": "vision", "state": "unavailable", "start_ms": 400, "end_ms": 600},
            {"stream": "vision", "state": "unknown", "start_ms": 800, "end_ms": 900},
        ],
    }


class EvidenceTraceTest(unittest.TestCase):
    def test_stages_and_gaps_remain_distinct(self):
        result = validate_trace(trace())
        self.assertEqual(set(result["stage_counts"].values()), {1})
        self.assertEqual(
            result["coverage"]["vision"],
            {"usable_ms": 300, "unavailable_ms": 200, "unknown_ms": 500},
        )
        self.assertEqual(result["coverage"]["audio"]["unknown_ms"], 1000)
        self.assertEqual(result["evidence"], "synthetic")

    def test_reject_overlap_bad_boundaries_and_implicit_delivery(self):
        for mutation in ("overlap", "bool", "end", "delivery", "unknown_key"):
            data = trace()
            if mutation == "overlap":
                data["windows"].append(
                    {"stream": "vision", "state": "usable", "start_ms": 399, "end_ms": 401}
                )
            elif mutation == "bool":
                data["events"][0]["t_ms"] = True
            elif mutation == "end":
                data["events"][0]["t_ms"] = 1000
            elif mutation == "delivery":
                data["evidence"] = "measured"
                for event in data["events"]:
                    event["source"] = "software"
            else:
                data["events"][0]["private"] = "unwanted"
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                validate_trace(data)

    def test_measured_delivery_requires_external_instrument(self):
        data = trace()
        data["evidence"] = "measured"
        for event in data["events"]:
            event["source"] = (
                "external_instrument" if event["stage"] == "delivered_signal" else "software"
            )
        self.assertEqual(validate_trace(data)["stage_counts"]["delivered_signal"], 1)

    def test_cli_validates_without_echoing_bad_input(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "trace.json"
            path.write_text(json.dumps(trace()))
            run = subprocess.run(
                [sys.executable, "-m", "floodlight.evidence_trace", str(path)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(run.returncode, 0)
            self.assertEqual(json.loads(run.stdout)["stage_counts"]["audio_dispatch"], 1)
            path.write_text('{"private-text":true}')
            run = subprocess.run(
                [sys.executable, "-m", "floodlight.evidence_trace", str(path)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(run.returncode, 1)
            self.assertNotIn("private-text", run.stderr)
            self.assertFalse(run.stdout)


if __name__ == "__main__":
    unittest.main()
