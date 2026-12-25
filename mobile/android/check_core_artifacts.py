#!/usr/bin/env python3
"""Compare Android metadata to the local desktop inventory without loading models."""

import csv
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REGISTRY = ROOT / "floodlight/models/registry.yaml"
ANDROID = ROOT / "mobile/android/app/src/main/assets/core-artifacts.csv"


def desktop_inventory():
    entries = {}
    current = None
    for line in REGISTRY.read_text(encoding="utf-8").splitlines():
        if match := re.fullmatch(r"- id: ([a-z][a-z0-9_-]*)", line):
            current = match.group(1)
            if current in entries:
                raise ValueError("duplicate desktop id")
            entries[current] = {}
        elif match := re.fullmatch(r"  (sha256|size_bytes): ([a-z0-9]+)", line):
            if current is None or match.group(1) in entries[current]:
                raise ValueError("invalid desktop field")
            entries[current][match.group(1)] = match.group(2)
    if not entries or any(set(fields) != {"sha256", "size_bytes"} for fields in entries.values()):
        raise ValueError("incomplete desktop inventory")
    return entries


def android_inventory():
    entries = {}
    with ANDROID.open(encoding="utf-8", newline="") as source:
        for row in csv.reader(line for line in source if not line.startswith("#")):
            if len(row) != 3 or row[0] in entries:
                raise ValueError("invalid Android inventory")
            entries[row[0]] = {"sha256": row[1], "size_bytes": row[2]}
    return entries


if __name__ == "__main__":
    if android_inventory() != desktop_inventory():
        raise SystemExit("Core artifact metadata differs from desktop inventory")
    print("Core artifact identities match local desktop metadata; no model was loaded.")
