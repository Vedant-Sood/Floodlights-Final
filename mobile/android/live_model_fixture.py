#!/usr/bin/env python3
"""Write or compare desktop references for the Android live AI labels and model check.

Labels need no model. References need the pinned weights in the local cache; nothing is downloaded.
"""

import sys
from pathlib import Path

import cv2
import numpy as np
import yaml

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.config import Scores  # noqa: E402
from floodlight.core.hazards.vision import VEHICLES  # noqa: E402
from floodlight.core.types import Frame  # noqa: E402
from floodlight.demo import chair  # noqa: E402

ASSETS = Path(__file__).parent / "app/src/main/assets"


def labels() -> dict[int, str]:
    return yaml.safe_load((ROOT / "floodlight/models/coco.yaml").read_text(encoding="utf-8"))


def threshold(label: str) -> float:
    scores = Scores()
    if label in VEHICLES:
        return scores.vehicle
    return scores.person if label == "person" else scores.default


def label_rows() -> str:
    rows = [f"{i}|{name}|{threshold(name)}" for i, name in labels().items()]
    return "\n".join(["# id|label|minimum score", *rows]) + "\n"


def picture() -> np.ndarray:
    """A generated chair, resized so that the phone exercises its own resizing."""
    return cv2.resize(chair(0), (640, 480), interpolation=cv2.INTER_AREA)


def references(image: np.ndarray) -> str:
    from floodlight.models.adapters.audio_cls import YamNet
    from floodlight.models.adapters.depth import DepthAnything
    from floodlight.models.adapters.detector import YoloX
    from floodlight.models.registry import model_cache
    from floodlight.models.runtime import open_session

    def session(name: str):
        (path,) = model_cache().glob(f"{name}-*.onnx")
        return open_session(path, [], 2)

    frame, names = Frame(0, image, "generated"), labels()
    detector = YoloX(session("detector"), names, {n: threshold(n) for n in names.values()})
    rows = ["# generated picture and 440 Hz tone; desktop CPU results"]
    for item in detector(frame):
        box = (f"{v:.5f}" for v in item.box_xyxy)
        rows.append("|".join(["object", item.label, f"{item.score:.4f}", *box]))
    depth = DepthAnything(session("depth"))(frame)
    rows += [f"depth|{y}|{x}|{depth[y, x]:.4f}" for y in range(3, 54, 6) for x in range(4, 96, 8)]
    tone = (0.4 * np.sin(2 * np.pi * 440 * np.arange(15360) / 16000)).astype(np.float32)
    scores = dict(YamNet(session("audio"), {i: str(i) for i in range(521)})(tone, 0))
    top = sorted(scores, key=scores.get, reverse=True)[:12]
    rows += [f"sound|{i}|{scores[i]:.4f}" for i in top]
    return "\n".join(rows) + "\n"


if __name__ == "__main__":
    label_path = ASSETS / "coco-labels.csv"
    if "--write" in sys.argv:
        label_path.write_text(label_rows(), encoding="utf-8", newline="\n")
        image = picture()
        cv2.imwrite(str(ASSETS / "live-check.png"), image)
        (ASSETS / "live-check.csv").write_text(references(image), encoding="utf-8", newline="\n")
    elif label_path.read_text(encoding="utf-8") != label_rows():
        raise SystemExit("Android live labels differ from the desktop configuration")
    else:
        print("Android live labels and thresholds match the desktop; no model was loaded.")
