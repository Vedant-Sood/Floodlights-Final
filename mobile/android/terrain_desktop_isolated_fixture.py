#!/usr/bin/env python3
"""Execute extracted desktop terrain arithmetic on generated planes, with network denied.

Only desktop AST function/class definitions are executed; no Floodlight package,
model, capture or ONNX import. Requires preinstalled NumPy and Linux seccomp.
"""

import ast
import ctypes
import errno
import runpy
import sys
from dataclasses import dataclass
from enum import StrEnum
from pathlib import Path

if sys.platform != "linux":
    raise SystemExit("Linux seccomp required")
lib = ctypes.CDLL("libseccomp.so.2", use_errno=True)
lib.seccomp_init.argtypes = [ctypes.c_uint32]
lib.seccomp_init.restype = ctypes.c_void_p
lib.seccomp_syscall_resolve_name.argtypes = [ctypes.c_char_p]
lib.seccomp_syscall_resolve_name.restype = ctypes.c_int
lib.seccomp_rule_add.argtypes = [ctypes.c_void_p, ctypes.c_uint32, ctypes.c_int, ctypes.c_uint]
lib.seccomp_load.argtypes = [ctypes.c_void_p]
lib.seccomp_release.argtypes = [ctypes.c_void_p]
ctx = lib.seccomp_init(0x7FFF0000)
if not ctx:
    raise SystemExit("seccomp init failed")
try:
    for name in (b"socket", b"connect", b"sendto", b"sendmsg", b"sendmmsg"):
        nr = lib.seccomp_syscall_resolve_name(name)
        if nr < 0 or lib.seccomp_rule_add(ctx, 0x00050000 | errno.EPERM, nr, 0) != 0:
            raise SystemExit("seccomp rule failed")
    if lib.seccomp_load(ctx) != 0:
        raise SystemExit("seccomp load failed")
finally:
    lib.seccomp_release(ctx)
import numpy as np  # noqa: E402 - loaded only after sockets are denied

root = Path(__file__).resolve().parents[2]


class HazardKind(StrEnum):
    DROP_OFF = "drop_off"
    HEAD_HEIGHT = "head_height"
    OBSTACLE = "obstacle"
    STAIRS_DOWN = "stairs_down"
    STAIRS_UP = "stairs_up"


class Severity:
    WARNING = 1


class Hazard:
    def __init__(self, kind, *args):
        self.kind = kind


namespace = {
    "np": np,
    "dataclass": dataclass,
    "HazardKind": HazardKind,
    "Severity": Severity,
    "Hazard": Hazard,
}


def source_nodes(path, names):
    tree = ast.parse(path.read_text())
    return [
        n for n in tree.body if isinstance(n, (ast.FunctionDef, ast.ClassDef)) and n.name in names
    ]


nodes = source_nodes(root / "floodlight/core/geometry.py", {"in_corridor"})
nodes += source_nodes(
    root / "floodlight/core/hazards/terrain.py",
    {"TerrainRules", "normalize", "_occupied", "TerrainHazards"},
)
assert len(nodes) == 5
future = ast.ImportFrom(module="__future__", names=[ast.alias(name="annotations")], level=0)
exec(
    compile(
        ast.fix_missing_locations(ast.Module(body=[future, *nodes], type_ignores=[])),
        "<isolated terrain AST>",
        "exec",
    ),
    namespace,
)
fixtures = runpy.run_path(str(Path(__file__).parent / "terrain_complete_formula_fixture.py"))
lines = ["# generated plane,synthetic cover,desktop persistent candidates"]
for kind, cover in fixtures["cases"]:
    raw = np.asarray(fixtures["plane"](kind), dtype=np.float32)
    boxes = {
        "none": [],
        "head": [(0.4, 0.2, 0.6, 0.3)],
        "middle": [(0.4, 0.6, 0.6, 0.7)],
        "both": [(0.4, 0.2, 0.6, 0.7)],
    }[cover]
    classifier = namespace["TerrainHazards"](namespace["TerrainRules"]())
    out = []
    for t in (0, 200, 400):
        out = classifier.evaluate(raw, boxes, t)
    names = "|".join(sorted(h.kind.name for h in out)) or "-"
    lines.append(f"{kind},{cover},{names}")
text = "\n".join(lines) + "\n"
fixture = Path(__file__).parent / "app/src/test/resources/terrain/desktop-isolated.csv"
if "--write" in sys.argv:
    fixture.write_text(text)
else:
    assert fixture.read_text() == text, "desktop terrain reference differs"
print(
    f"{len(fixtures['cases'])} extracted desktop terrain cases verified, "
    f"NumPy {np.__version__}, sockets denied"
)
