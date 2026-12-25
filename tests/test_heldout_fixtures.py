"""Synthetic paired replay fixture integrity, not detector accuracy."""

import hashlib
import json

import numpy as np
import soundfile as sf

from floodlight.heldout_fixtures import CASES, generate
from floodlight.replay_eval import read_scenarios


def test_paired_cases_are_reproducible_and_valid(tmp_path):
    first, second = tmp_path / "first", tmp_path / "second"
    generate(first)
    generate(second)
    for mode in ("camera_only", "camera_audio"):
        records = read_scenarios(first / mode)
        assert len(records) == len(CASES)
        assert sum(bool(record.labels) for record in records) == sum(
            positive for positive, _ in CASES.values()
        )
        assert all(record.duration_ms == 5000 for record in records)
        assert all(bool(record.audio) == (mode == "camera_audio") for record in records)
        for name in CASES:
            a, b = first / mode / name, second / mode / name
            for item in ("video.mp4", "labels.json"):
                assert (
                    hashlib.sha256((a / item).read_bytes()).digest()
                    == hashlib.sha256((b / item).read_bytes()).digest()
                )
            if mode == "camera_audio":
                assert (a / "audio.wav").read_bytes() == (b / "audio.wav").read_bytes()
    for name, (positive, sound) in CASES.items():
        quiet, audio = first / "camera_only" / name, first / "camera_audio" / name
        assert (quiet / "video.mp4").read_bytes() == (audio / "video.mp4").read_bytes()
        assert json.loads((quiet / "labels.json").read_text()) == json.loads(
            (audio / "labels.json").read_text()
        )
        assert bool(json.loads((quiet / "labels.json").read_text())) == positive
        samples, rate = sf.read(audio / "audio.wav")
        assert rate == 16000 and len(samples) == 80000
        assert bool(np.any(samples)) == (sound != "silence")
