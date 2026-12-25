#!/usr/bin/env python3
"""Generate/check TSV from the supplied, hashed synthetic OpenCV reference. No cv2."""

import hashlib
import json
import pathlib
import sys

root = pathlib.Path(__file__).parent / "app/src/test/resources/opencv-multisize"
raw = (root / "reference.json").read_bytes()
assert (
    hashlib.sha256(raw).hexdigest()
    == "99825ab35841cb1c6363d8e1e18f9cdd938bff8517aacb9a48d9b358b84b9bc3"
)


def nums(x):
    return ",".join(str(y) for y in x)


def samples(x):
    return ";".join(
        nums(z["yx"] + (z["value"] if isinstance(z["value"], list) else [z["value"]])) for z in x
    )


rows = []
for c in json.loads(raw)["cases"]:
    d, z = c["detector"], c["depth"]
    rows.append(
        "\t".join(
            [
                nums(c["input_wh"]),
                nums([v for row in c["input_bgr_u8"] for pix in row for v in pix]),
                nums(d["target_wh"]),
                d["sha256_u8_hwc"],
                samples(d["samples"]),
                samples(d["resized_edge_samples"]),
                nums(z["input_target_wh"]),
                z["rgb_u8_sha256_hwc"],
                samples(z["rgb_samples"]),
                z["normalized_f32le_sha256_hwc"],
                samples(z["normalized_samples"]),
                nums([v for row in z["plane_f32"] for v in row]),
                z["output_f32le_sha256"],
                samples(z["output_samples"]),
            ]
        )
    )
out = ("\n".join(rows) + "\n").encode()
path = root / "cases.tsv"
if "--write" in sys.argv:
    path.write_bytes(out)
else:
    assert path.read_bytes() == out, "fixture TSV does not match source JSON"
print("six-case reference TSV matches supplied JSON")
