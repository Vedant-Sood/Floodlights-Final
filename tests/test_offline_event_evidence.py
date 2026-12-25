"""Exercise scoring and association with injected events, never model output."""

import unittest

from floodlight.core.arbiter import AlertArbiter
from floodlight.core.fusion import fuse
from floodlight.core.types import Announcement, Hazard, HazardKind, Severity
from floodlight.event_eval import Dispatch, Label, Measurements


class EventEvidenceTest(unittest.TestCase):
    def test_modes_keep_misses_duplicates_and_degraded_negatives_separate(self):
        label = Label(t_start_ms=0, t_end_ms=4000, kind="obstacle", severity_min="WARNING")
        first = Dispatch(HazardKind.OBSTACLE, Severity.WARNING, 500, 450)
        duplicate = Dispatch(HazardKind.OBSTACLE, Severity.WARNING, 1000, 950)
        camera = Measurements()
        camera.add([label], [first, duplicate], 5000)
        camera_audio = Measurements()
        camera_audio.add([label], [], 5000, degraded=True)
        camera_audio.add([], [], 5000, degraded=True)
        only_row = camera.report()["per_kind"]["obstacle"]
        combined = camera_audio.report()
        self.assertEqual(
            (only_row["matched"], only_row["missed"], only_row["duplicates"]), (1, 0, 1)
        )
        self.assertEqual(combined["per_kind"]["obstacle"]["missed"], 1)
        self.assertEqual(combined["negative_usable_ms"], 0)
        self.assertIsNone(combined["negative_false_alerts_per_minute"])

    def test_temporal_coincidence_without_direction_does_not_associate(self):
        vision = Hazard(
            HazardKind.VEHICLE_APPROACHING, Severity.WARNING, 10, None, 1, 0.9, "vision", 7, 1000
        )
        mono = Hazard(HazardKind.HORN, Severity.WARNING, None, None, None, 0.9, "audio", None, 1000)
        directional = Hazard(
            HazardKind.HORN, Severity.WARNING, 10, None, None, 0.9, "audio", None, 1000
        )
        self.assertEqual(fuse(vision, [mono], plausible_tracks=1), vision)
        self.assertEqual(fuse(vision, [directional], plausible_tracks=2), vision)
        self.assertEqual(fuse(vision, [directional], plausible_tracks=1).source, "fused")

    def test_optional_queue_cancellation_and_expiry_preserve_critical(self):
        queue = AlertArbiter()
        for index in range(100):
            queue.submit(
                Announcement(
                    "Optional", Severity.INFO, None, None, f"snapshot:{index}", False, 500
                ),
                index,
            )
        critical = Announcement("Stop", Severity.CRITICAL, None, None, "hazard", True, 1000)
        queue.submit(critical, 100)
        queue.cancel_prefix("snapshot:")
        self.assertEqual(queue.pop(101, playing=Severity.INFO), critical)
        self.assertIsNone(queue.pop(101))

        queue.submit(
            Announcement("Old", Severity.INFO, None, None, "snapshot:new", False, 200), 102
        )
        self.assertIsNone(queue.pop(200))


if __name__ == "__main__":
    unittest.main()
