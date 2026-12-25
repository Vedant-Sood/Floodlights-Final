"""Synthetic integration of trace, event matching and observation coverage."""

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from floodlight.fixture_trace_adapter import evaluate_fixture


def fixture():
    return {
        "trace": {
            "duration_ms": 1000,
            "evidence": "synthetic",
            "events": [
                {"stage": "audio_dispatch", "t_ms": 150, "source": "synthetic"},
                {"stage": "delivered_signal", "t_ms": 250, "source": "synthetic"},
                {"stage": "audio_dispatch", "t_ms": 650, "source": "synthetic"},
                {"stage": "delivered_signal", "t_ms": 680, "source": "synthetic"},
                {"stage": "delivered_signal", "t_ms": 900, "source": "synthetic"},
            ],
            "windows": [
                {"stream": "vision", "state": "usable", "start_ms": 0, "end_ms": 800},
                {"stream": "vision", "state": "unavailable", "start_ms": 800, "end_ms": 1000},
                {"stream": "output", "state": "usable", "start_ms": 0, "end_ms": 400},
                {"stream": "output", "state": "unavailable", "start_ms": 400, "end_ms": 500},
                {"stream": "output", "state": "usable", "start_ms": 600, "end_ms": 1000},
            ],
        },
        "labels": [
            {"t_start_ms": 0, "t_end_ms": 200, "kind": "obstacle", "severity_min": "WARNING"},
            {"t_start_ms": 500, "t_end_ms": 700, "kind": "obstacle", "severity_min": "WARNING"},
        ],
        "dispatches": [
            {"event_index": 0, "kind": "obstacle", "severity": "WARNING", "capture_ms": 100},
            {"event_index": 2, "kind": "obstacle", "severity": "WARNING", "capture_ms": 600},
        ],
        "delivery_links": [
            {"dispatch_index": 0, "signal_index": 1},
            {"dispatch_index": 2, "signal_index": 3},
        ],
        "required_streams": ["vision", "output"],
    }


class FixtureAdapterTest(unittest.TestCase):
    def test_explicit_links_and_combined_coverage(self):
        result = evaluate_fixture(fixture())
        self.assertIsNone(result["synthetic_negative_dispatch_metric"])
        self.assertEqual(
            result["required_stream_coverage"],
            {"usable_ms": 600, "unavailable_ms": 300, "unknown_ms": 100},
        )
        self.assertEqual(result["dispatch_scores"]["matched"], 2)
        self.assertIsNone(result["dispatch_scores"]["negative_false_alerts_per_minute"])
        self.assertEqual(
            result["matched_dispatch_links"],
            {"signal_by_deadline": 1, "signal_after_deadline": 1, "signal_not_observed": 0},
        )
        self.assertEqual(result["unlinked_signal_observations"], 1)

    def test_no_inferred_link_from_coincident_signal(self):
        data = fixture()
        data["delivery_links"] = []
        data["trace"]["events"][1]["t_ms"] = 150
        result = evaluate_fixture(data)
        self.assertEqual(result["matched_dispatch_links"]["signal_not_observed"], 2)
        self.assertEqual(result["unlinked_signal_observations"], 3)

    def test_overlapping_labels_keep_dispatch_and_signal_matching(self):
        data = fixture()
        data["labels"][1] = {
            "t_start_ms": 0,
            "t_end_ms": 300,
            "kind": "obstacle",
            "severity_min": "WARNING",
        }
        data["trace"]["events"][2]["t_ms"] = 350
        data["dispatches"][1]["capture_ms"] = 300
        result = evaluate_fixture(data)
        self.assertEqual(result["dispatch_scores"]["matched"], 2)
        self.assertEqual(result["dispatch_scores"]["late"], 1)
        self.assertEqual(result["matched_dispatch_links"]["signal_after_deadline"], 2)

    def test_usable_and_unknown_boundaries_without_unavailable(self):
        data = fixture()
        data["trace"]["windows"] = [
            {"stream": "vision", "state": "usable", "start_ms": 0, "end_ms": 500}
        ]
        data["required_streams"] = ["vision"]
        self.assertEqual(
            evaluate_fixture(data)["required_stream_coverage"],
            {"usable_ms": 500, "unavailable_ms": 0, "unknown_ms": 500},
        )

    def test_reject_invalid_links_and_measured_evidence(self):
        for mutation in (
            "duplicate_signal",
            "duplicate_dispatch",
            "earlier_signal",
            "missing_metadata",
            "measured",
            "invalid_window",
        ):
            data = fixture()
            if mutation == "duplicate_signal":
                data["delivery_links"][1]["signal_index"] = 1
            elif mutation == "duplicate_dispatch":
                data["delivery_links"][1]["dispatch_index"] = 0
            elif mutation == "earlier_signal":
                data["trace"]["events"][1]["t_ms"] = 149
            elif mutation == "missing_metadata":
                data["dispatches"].pop()
            elif mutation == "measured":
                data["trace"]["evidence"] = "measured"
            else:
                data["trace"]["windows"][1]["start_ms"] = 799
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                evaluate_fixture(data)

    def test_cli_and_degraded_negative(self):
        data = fixture()
        data["labels"] = []
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "fixture.json"
            path.write_text(json.dumps(data))
            run = subprocess.run(
                [sys.executable, "-m", "floodlight.fixture_trace_adapter", str(path)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(run.returncode, 0, run.stderr)
            result = json.loads(run.stdout)
            self.assertEqual(result["dispatch_scores"]["negative_usable_ms"], 0)
            self.assertIsNone(result["dispatch_scores"]["negative_false_alerts_per_minute"])
            self.assertEqual(
                result["synthetic_negative_dispatch_metric"]["warning_dispatches_usable"], 2
            )

    def test_partial_negative_counts_dispatch_boundaries_by_observation_state(self):
        data = fixture()
        data["labels"] = []
        data["delivery_links"] = []
        stamps = [0, 399, 400, 499, 500, 599, 600, 799, 800, 999]
        data["trace"]["events"] = [
            {"stage": "audio_dispatch", "t_ms": t, "source": "synthetic"} for t in stamps
        ] + [{"stage": "delivered_signal", "t_ms": 150, "source": "synthetic"}]
        data["dispatches"] = [
            {"event_index": i, "kind": "obstacle", "severity": "WARNING", "capture_ms": t}
            for i, t in enumerate(stamps)
        ]
        data["trace"]["windows"].reverse()
        result = evaluate_fixture(data)
        self.assertEqual(
            result["synthetic_negative_dispatch_metric"],
            {
                "usable_ms": 600,
                "warning_dispatches_usable": 4,
                "warning_dispatches_unavailable": 4,
                "warning_dispatches_unknown": 2,
                "usable_warning_dispatches_per_minute": 400,
            },
        )
        self.assertEqual(result["dispatch_scores"]["false_alerts_per_minute"], 600)
        self.assertIsNone(result["dispatch_scores"]["negative_false_alerts_per_minute"])

    def test_negative_zero_usable_and_info_do_not_create_a_rate(self):
        data = fixture()
        data["labels"] = []
        data["trace"]["windows"] = []
        data["dispatches"][0]["severity"] = "INFO"
        result = evaluate_fixture(data)["synthetic_negative_dispatch_metric"]
        self.assertEqual(result["usable_ms"], 0)
        self.assertIsNone(result["usable_warning_dispatches_per_minute"])
        self.assertEqual(result["warning_dispatches_unknown"], 1)

    def test_dispatch_time_not_capture_time_controls_window_membership(self):
        data = fixture()
        data["labels"] = []
        # This capture is in the unavailable interval; its dispatch is usable.
        data["dispatches"][1]["capture_ms"] = 450
        result = evaluate_fixture(data)["synthetic_negative_dispatch_metric"]
        self.assertEqual(result["warning_dispatches_usable"], 2)
        self.assertEqual(result["usable_warning_dispatches_per_minute"], 200)

    def test_fully_usable_empty_negative_has_defined_zero_rate(self):
        data = fixture()
        data["labels"] = []
        data["trace"]["events"] = []
        data["dispatches"] = []
        data["delivery_links"] = []
        data["required_streams"] = ["vision"]
        data["trace"]["windows"] = [
            {"stream": "vision", "state": "usable", "start_ms": 0, "end_ms": 1000}
        ]
        result = evaluate_fixture(data)["synthetic_negative_dispatch_metric"]
        self.assertEqual(result["usable_ms"], 1000)
        self.assertEqual(result["usable_warning_dispatches_per_minute"], 0)


if __name__ == "__main__":
    unittest.main()
