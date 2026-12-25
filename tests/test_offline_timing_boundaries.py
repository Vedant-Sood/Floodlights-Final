"""Deterministic boundary checks; no model or device execution."""

import unittest

from floodlight.core.freshness import Freshness
from floodlight.core.types import HazardKind, Severity
from floodlight.event_eval import Dispatch, Label, Measurements


class TimingBoundaries(unittest.TestCase):
    def test_freshness_age_and_order_boundaries(self):
        gate = Freshness(300)
        self.assertTrue(gate.accept(100, 400))
        self.assertFalse(gate.accept(100, 400))
        self.assertFalse(gate.accept(101, 402))
        self.assertFalse(gate.accept(500, 499))
        self.assertTrue(gate.accept(101, 401))

    def test_deadline_grace_duplicate_and_miss(self):
        labels = [
            Label(t_start_ms=0, t_end_ms=100, kind="obstacle", severity_min="CRITICAL"),
            Label(t_start_ms=1000, t_end_ms=1100, kind="obstacle", severity_min="CRITICAL"),
            Label(t_start_ms=2000, t_end_ms=2100, kind="obstacle", severity_min="CRITICAL"),
        ]
        alerts = [
            Dispatch(HazardKind.OBSTACLE, Severity.CRITICAL, t, c)
            for t, c in [(100, 100), (150, 100), (1600, 1100), (2601, 2100)]
        ]
        score = Measurements()
        score.add(labels, alerts, 3000)
        row = score.report()["per_kind"]["obstacle"]
        self.assertEqual(
            (row["matched"], row["late"], row["missed"], row["duplicates"]), (2, 1, 1, 1)
        )
        self.assertEqual(score.report()["timely_critical_recall"], 1 / 3)

    def test_degraded_negative_excluded_from_usable_denominator(self):
        score = Measurements()
        score.add(
            [], [Dispatch(HazardKind.OBSTACLE, Severity.WARNING, 10, 10)], 30000, degraded=True
        )
        score.add([], [], 30000, degraded=False)
        report = score.report()
        self.assertEqual(report["negative_usable_ms"], 30000)
        self.assertEqual(report["negative_false_alerts_per_minute"], 0)
        self.assertEqual(report["false_alerts_per_minute"], 1)


if __name__ == "__main__":
    unittest.main()
