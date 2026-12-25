#!/usr/bin/env python3
"""Extract supplied synthetic reference vectors; no OpenCV, ONNX or network."""

import hashlib
import json
import sys
from pathlib import Path

ROOT = Path(__file__).parent / "app/src/test/resources/opencv-reference"
SHA = "0f737b381ae6d98e153d7a0b45674fb90bddabbe377b82d68fd0eb7e71bd4f69"


def render():
    source = (ROOT / "reference.json").read_bytes()
    if hashlib.sha256(source).hexdigest() != SHA:
        raise ValueError("Unexpected source fixture digest")
    doc = json.loads(source)
    outputs = {}
    outputs["source.csv"] = "".join(
        f"{x},{y},{','.join(map(str, pixel))}\n"
        for y, row in enumerate(doc["input_bgr_uint8_hwc"])
        for x, pixel in enumerate(row)
    )
    outputs["detector.csv"] = "".join(
        f"{x},{y},{','.join(map(str, pixel))}\n"
        for y, row in enumerate(doc["detector"]["padded_bgr_uint8_hwc"])
        for x, pixel in enumerate(row)
    )
    depth = doc["depth"]
    outputs["depth-norm.csv"] = "".join(
        f"{x},{y},{','.join(map(str, depth['rgb_uint8_hwc'][y][x]))},"
        f"{','.join(map(str, depth['normalized_float32_hwc'][y][x]))}\n"
        for y in range(len(depth["rgb_uint8_hwc"]))
        for x in range(len(depth["rgb_uint8_hwc"][y]))
    )
    for name, key in (
        ("linear-small.csv", "linear_float32"),
        ("linear-96x54.csv", "production_linear_float32"),
    ):
        outputs[name] = "".join(
            f"{x},{y},{value}\n" for y, row in enumerate(depth[key]) for x, value in enumerate(row)
        )
    nms = doc["nms"]
    selected = nms["kept_global_indices_in_class_order"]
    outputs["nms.csv"] = "".join(
        ",".join(
            map(
                str,
                (
                    index,
                    *box,
                    nms["scores"][index],
                    nms["classes"][index],
                    selected.index(index) if index in selected else -1,
                ),
            )
        )
        + "\n"
        for index, box in enumerate(nms["boxes_xywh"])
    )
    return outputs


if __name__ == "__main__":
    vectors = render()
    if "--write" in sys.argv:
        for name, text in vectors.items():
            (ROOT / name).write_text(text)
    elif any((ROOT / name).read_text() != text for name, text in vectors.items()):
        raise SystemExit("Extracted vectors differ from supplied reference")
    else:
        print("Extracted vectors match the supplied synthetic reference digest.")
