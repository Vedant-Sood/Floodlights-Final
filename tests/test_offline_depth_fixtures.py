"""Exercise relative-depth invariants without ONNX Runtime or device access."""

import unittest

from floodlight.core.hazards.terrain import TerrainHazards, TerrainRules
from floodlight.core.types import HazardKind
from floodlight.relative_depth_fixtures import cases


class RelativeDepthFixturesTest(unittest.TestCase):
    def test_schematic_patterns_are_non_metric(self):
        expected = {
            "flat": set(),
            "upper": {HazardKind.HEAD_HEIGHT},
            "center": {HazardKind.OBSTACLE},
            "lower_edge": {HazardKind.DROP_OFF},
        }
        for name, depth in cases().items():
            with self.subTest(name=name):
                terrain = TerrainHazards(TerrainRules())
                self.assertEqual(terrain.evaluate(depth, (), 0), [])
                self.assertEqual(terrain.evaluate(depth, (), 200), [])
                alerts = terrain.evaluate(depth, (), 400)
                self.assertEqual({alert.kind for alert in alerts}, expected[name])
                self.assertTrue(all(alert.distance_m is None for alert in alerts))
                self.assertTrue(all(not alert.metric_distance for alert in alerts))

    def test_temporal_gap_clears_persistence(self):
        depth = cases()["center"]
        terrain = TerrainHazards(TerrainRules())
        terrain.evaluate(depth, (), 0)
        terrain.evaluate(depth, (), 200)
        self.assertEqual(terrain.evaluate(depth, (), 1200), [])
        self.assertEqual(terrain.evaluate(depth, (), 1400), [])
        self.assertEqual(terrain.evaluate(depth, (), 1600)[0].kind, HazardKind.OBSTACLE)


if __name__ == "__main__":
    unittest.main()
