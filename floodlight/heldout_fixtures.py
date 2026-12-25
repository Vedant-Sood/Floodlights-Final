"""Fixed synthetic stress cases for paired offline replay, not field validation.

Run ``python -m floodlight.heldout_fixtures DIRECTORY`` to create two separate
inputs for ``floodlight eval``. The case descriptions and labels are frozen
before running the models; never select thresholds from these drawings.
"""

import argparse
import hashlib
import json
import shutil
from pathlib import Path

import cv2
import numpy as np
import soundfile as sf

FPS = 15
SECONDS = 5
WIDTH, HEIGHT = 640, 360

# A label describes the synthetic object, including when obscured. It does not
# imply that the model can see it, or that the drawing represents a real scene.
CASES = {
    "chair_center": (True, "tone"),
    "seated_person": (True, "tone"),
    "chair_dark": (True, "tone"),
    "chair_occluded": (True, "tone"),
    "empty_texture": (False, "tone"),
    "empty_dark": (False, "tone"),
    "camera_covered": (False, "silence"),
    "chair_outside_corridor": (False, "pulse"),
    "seated_person_occluded": (True, "noise"),
    "chair_dark_interval": (True, "chirp"),
    "chair_black_interval": (True, "audio_gap"),
    "overhead_bar": (True, "pulse"),
    "striped_flat_control": (False, "chirp"),
}


def _condition(modality: str, condition: str, start_ms: int, end_ms: int) -> dict[str, object]:
    return {
        "modality": modality,
        "condition": condition,
        "start_ms": start_ms,
        "end_ms": end_ms,
        "applies_to": "camera_audio" if modality == "audio" else "both_modes",
    }


# These describe constructed input pixels and samples, not observed sensor
# availability. End times are exclusive and aligned to frame/sample boundaries.
INPUT_CONDITIONS = {
    "camera_covered": [
        _condition("camera", "black_frames", 0, 5000),
        _condition("audio", "silence", 0, 5000),
    ],
    "chair_dark": [_condition("camera", "dark_frames", 0, 5000)],
    "empty_dark": [_condition("camera", "dark_frames", 0, 5000)],
    "chair_dark_interval": [_condition("camera", "dark_frames", 1000, 3000)],
    "chair_black_interval": [
        _condition("camera", "black_frames", 1000, 3000),
        _condition("audio", "silence", 1000, 3000),
    ],
}

_ORIGINAL_CASES = {
    "chair_center",
    "seated_person",
    "chair_dark",
    "chair_occluded",
    "empty_texture",
    "empty_dark",
    "camera_covered",
}


def _scene(name: str) -> np.ndarray:
    # Keep the original cases unchanged; new cases have distinct backgrounds.
    seed = (
        125
        if name in _ORIGINAL_CASES
        else int.from_bytes(hashlib.sha256(name.encode("ascii")).digest()[:4], "big")
    )
    rng = np.random.default_rng(seed)
    image = rng.integers(145, 195, (HEIGHT, WIDTH, 3), dtype=np.uint8)
    cv2.rectangle(image, (0, 255), (WIDTH, HEIGHT), (125, 144, 157), -1)
    if name in {
        "chair_center",
        "chair_dark",
        "chair_occluded",
        "chair_dark_interval",
        "chair_black_interval",
        "seated_person",
        "seated_person_occluded",
    }:
        # A new schematic drawing, not either development chair asset.
        cv2.rectangle(image, (230, 62), (396, 205), (64, 87, 109), -1)
        cv2.rectangle(image, (210, 199), (416, 226), (53, 73, 94), -1)
        for x in (227, 392):
            cv2.line(image, (x, 225), (x, 348), (42, 48, 55), 13)
    if name in {"seated_person", "seated_person_occluded"}:
        cv2.circle(image, (313, 76), 32, (105, 155, 195), -1)
        cv2.rectangle(image, (277, 108), (348, 205), (60, 105, 140), -1)
        cv2.line(image, (290, 202), (266, 292), (72, 85, 103), 22)
        cv2.line(image, (335, 202), (368, 292), (72, 85, 103), 22)
    if name == "chair_occluded":
        cv2.rectangle(image, (282, 58), (358, 300), (90, 125, 100), -1)
    if name == "seated_person_occluded":
        cv2.rectangle(image, (300, 60), (380, 310), (90, 125, 100), -1)
    if name == "chair_outside_corridor":
        cv2.rectangle(image, (20, 140), (100, 245), (64, 87, 109), -1)
        cv2.line(image, (30, 245), (30, 340), (42, 48, 55), 10)
        cv2.line(image, (90, 245), (90, 340), (42, 48, 55), 10)
    if name == "overhead_bar":
        cv2.rectangle(image, (180, 50), (460, 108), (35, 47, 58), -1)
    if name == "striped_flat_control":
        for y in (210, 235, 260, 285, 310):
            cv2.line(image, (120, y), (520, y), (80, 85, 90), 4)
    if name in {"chair_dark", "empty_dark"}:
        image //= 20
    if name == "camera_covered":
        image.fill(0)
    return image


def _frame(name: str, image: np.ndarray, index: int) -> np.ndarray:
    if name == "camera_covered" or (name == "chair_black_interval" and 15 <= index < 45):
        return np.zeros_like(image)
    frame = np.roll(image, index % 4, axis=1)
    if name == "chair_dark_interval" and 15 <= index < 45:
        return np.asarray(frame // 20)
    return frame


def _sound(name: str, sound: str) -> np.ndarray:
    t = np.arange(16000 * SECONDS) / 16000
    if sound == "silence":
        return np.zeros_like(t)
    if sound == "tone":
        return 0.04 * np.sin(2 * np.pi * 417 * t)
    if sound == "pulse":
        return 0.04 * np.sin(2 * np.pi * 310 * t) * ((t % 0.8) < 0.22)
    if sound == "chirp":
        return 0.04 * np.sin(2 * np.pi * (260 * t + 80 * t * t))
    if sound == "noise":
        seed = int.from_bytes(hashlib.sha256(name.encode("ascii")).digest()[:4], "big")
        return np.random.default_rng(seed).uniform(-0.04, 0.04, len(t))
    if sound == "audio_gap":
        samples = 0.04 * np.sin(2 * np.pi * 417 * t)
        samples[16000:48000] = 0
        return samples
    raise ValueError("Unknown synthetic sound.")


def generate(root: Path) -> None:
    """Create paired, generated inputs beneath a new directory.

    Camera-only and camera+audio are separate datasets because the evaluator
    rejects duplicated video within a dataset. Tones are ambiguous stimuli,
    not recorded horns, sirens or evidence of recognition. Silence is an input
    condition; health notices and missing fresh results must be examined.
    Black frames simulate a covered camera, not a camera disconnect or stall.
    """
    root.mkdir(parents=True, exist_ok=False)
    for name, (positive, sound) in CASES.items():
        image = _scene(name)
        labels = (
            [
                {
                    "t_start_ms": 0,
                    "t_end_ms": SECONDS * 1000,
                    "kind": "head_height" if name == "overhead_bar" else "obstacle",
                    "severity_min": "WARNING",
                }
            ]
            if positive
            else []
        )
        for mode in ("camera_only", "camera_audio"):
            directory = root / mode / name
            directory.mkdir(parents=True)
            video = directory / "video.mp4"
            if mode == "camera_audio":
                shutil.copyfile(root / "camera_only" / name / "video.mp4", video)
            else:
                fourcc = cv2.VideoWriter_fourcc(*"mp4v")  # type: ignore[attr-defined]
                writer = cv2.VideoWriter(str(video), fourcc, FPS, (WIDTH, HEIGHT))
                try:
                    if not writer.isOpened():
                        raise OSError("MP4 video encoder unavailable.")
                    for index in range(FPS * SECONDS):
                        # Preserve the black covered-camera stimulus.
                        writer.write(_frame(name, image, index))
                finally:
                    writer.release()
            (directory / "labels.json").write_text(json.dumps(labels), encoding="utf-8")
            if mode == "camera_audio":
                sf.write(directory / "audio.wav", _sound(name, sound), 16000, subtype="PCM_16")
    manifest = {
        "schema": "floodlight-generated-input-conditions-v1",
        "meaning": (
            "Constructed stimuli only; actual sensor and inference availability are not measured."
        ),
        "cases": {
            name: {
                "conditions": INPUT_CONDITIONS.get(name, []),
                "sound": sound,
                "video_sha256": hashlib.sha256(
                    (root / "camera_audio" / name / "video.mp4").read_bytes()
                ).hexdigest(),
                "labels_sha256": hashlib.sha256(
                    (root / "camera_audio" / name / "labels.json").read_bytes()
                ).hexdigest(),
                "audio_sha256": hashlib.sha256(
                    (root / "camera_audio" / name / "audio.wav").read_bytes()
                ).hexdigest(),
            }
            for name, (_, sound) in CASES.items()
        },
    }
    (root / "input_conditions.json").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
    )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="New output directory")
    args = parser.parse_args()
    generate(args.directory)


if __name__ == "__main__":
    main()
