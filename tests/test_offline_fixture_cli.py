"""Independent checks of generated fixture bytes, not model accuracy."""

import hashlib
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import cv2
import numpy as np
import soundfile as sf

from floodlight.heldout_fixtures import CASES


class FixtureCliTest(unittest.TestCase):
    def test_cli_pairs_are_reproducible_and_conditions_match_inputs(self):
        with tempfile.TemporaryDirectory() as temp:
            roots = [Path(temp) / "one", Path(temp) / "two"]
            for root in roots:
                subprocess.run(
                    [sys.executable, "-m", "floodlight.heldout_fixtures", str(root)],
                    check=True,
                    capture_output=True,
                    text=True,
                    env=os.environ.copy(),
                )
            manifests = [json.loads((root / "input_conditions.json").read_text()) for root in roots]
            self.assertEqual(manifests[0], manifests[1])
            self.assertEqual(set(manifests[0]["cases"]), set(CASES))
            video_hashes = set()
            for name in CASES:
                first = roots[0] / "camera_only" / name
                paired = roots[0] / "camera_audio" / name
                second = roots[1] / "camera_audio" / name
                for filename in ("video.mp4", "labels.json"):
                    self.assertEqual(
                        (first / filename).read_bytes(), (paired / filename).read_bytes()
                    )
                    self.assertEqual(
                        (paired / filename).read_bytes(), (second / filename).read_bytes()
                    )
                self.assertFalse((first / "audio.wav").exists())
                self.assertEqual(
                    (paired / "audio.wav").read_bytes(), (second / "audio.wav").read_bytes()
                )
                digest = hashlib.sha256((paired / "video.mp4").read_bytes()).hexdigest()
                self.assertEqual(digest, manifests[0]["cases"][name]["video_sha256"])
                video_hashes.add(digest)
            self.assertEqual(len(video_hashes), len(CASES))

            for name, (positive, _) in CASES.items():
                case_dir = roots[0] / "camera_audio" / name
                labels = json.loads((case_dir / "labels.json").read_text())
                self.assertEqual(bool(labels), positive)
                for label in labels:
                    self.assertEqual((label["t_start_ms"], label["t_end_ms"]), (0, 5000))
                    self.assertNotIn("distance_m", label)
                for condition in manifests[0]["cases"][name]["conditions"]:
                    self.assertLess(condition["start_ms"], condition["end_ms"])
                    self.assertGreaterEqual(condition["start_ms"], 0)
                    self.assertLessEqual(condition["end_ms"], 5000)
                    self.assertEqual(
                        condition["applies_to"],
                        "camera_audio" if condition["modality"] == "audio" else "both_modes",
                    )
            sounds = {
                manifests[0]["cases"][name]["sound"]: manifests[0]["cases"][name]["audio_sha256"]
                for name in CASES
            }
            self.assertEqual(len(set(sounds.values())), len(sounds))

            case = roots[0] / "camera_audio" / "chair_black_interval"
            video = cv2.VideoCapture(str(case / "video.mp4"))
            try:
                frames = []
                for frame_number in (5, 20, 55):
                    video.set(cv2.CAP_PROP_POS_FRAMES, frame_number)
                    ok, frame = video.read()
                    self.assertTrue(ok)
                    frames.append(frame)
            finally:
                video.release()
            self.assertGreater(float(frames[0].mean()), 10)
            self.assertLess(float(frames[1].mean()), 1)
            self.assertGreater(float(frames[2].mean()), 10)
            audio, rate = sf.read(case / "audio.wav")
            self.assertEqual(rate, 16000)
            self.assertTrue(np.any(audio[:16000]))
            self.assertFalse(np.any(audio[16000:48000]))
            self.assertTrue(np.any(audio[48000:]))
            labels = json.loads((case / "labels.json").read_text())
            self.assertEqual(labels[0]["kind"], "obstacle")
            self.assertNotIn("distance_m", labels[0])


if __name__ == "__main__":
    unittest.main()
