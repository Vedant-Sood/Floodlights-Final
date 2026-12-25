#!/usr/bin/env python3
"""Extract binary JVM fixtures from supplied desktop JSON, using only stdlib."""

import gzip
import hashlib
import json
import struct
import sys
from pathlib import Path

root = Path(__file__).parent / "app/src/test/resources/resample-desktop"
source_path = Path(sys.argv[2]) if len(sys.argv) == 3 and sys.argv[1] == "--write" else None
if source_path:
    raw = source_path.read_bytes()
else:
    raw = gzip.decompress((root / "reference.json.gz").read_bytes())
assert (
    hashlib.sha256(raw).hexdigest()
    == "03a0527643befd835f66695246e07d4fde5ee6ac8b076ba95e3b52a2a246cac4"
)
data = json.loads(raw)
assert len(data["cases"]) == 12
out = bytearray(b"FMR1") + struct.pack("<I", len(data["cases"]))
kinds = ["impulse", "tone_1k", "tone_12k", "boundary_impulse"]
for case in data["cases"]:
    rate = case["rate"]
    n = rate // 10
    kind = kinds.index(case["kind"])
    assert len(case["input_blocks_f32"]) == 2 and len(case["output_blocks_f32"]) == 2
    out += struct.pack("<II", rate, kind)
    for i in range(2):
        source = case["input_blocks_f32"][i]
        target = case["output_blocks_f32"][i]
        assert len(source) == n and len(target) == 1600
        ins = struct.pack(f"<{n}f", *source)
        expected = struct.pack("<1600f", *target)
        assert hashlib.sha256(expected).hexdigest() == case["output_sha256_f32le"][i]
        out += ins + expected
compressed = gzip.compress(bytes(out), mtime=0)
if source_path:
    (root / "reference.json.gz").write_bytes(gzip.compress(raw, mtime=0))
    (root / "cases.bin.gz").write_bytes(compressed)
else:
    assert gzip.decompress((root / "cases.bin.gz").read_bytes()) == out
print("12 supplied desktop cases and 24 output hashes verified")
