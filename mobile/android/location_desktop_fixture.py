#!/usr/bin/env python3
"""Generate/check synthetic coordinate validity using only desktop's pure function AST."""

import ast
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[2]
source = root / "floodlight/core/guidance.py"
module = ast.parse(source.read_text())
function = next(n for n in module.body if isinstance(n, ast.FunctionDef) and n.name == "coordinate")
# Annotations are omitted so this check executes only the standalone arithmetic/guard.
function.returns = None
for argument in function.args.args:
    argument.annotation = None
namespace = {}
exec(
    compile(
        ast.fix_missing_locations(ast.Module(body=[function], type_ignores=[])), str(source), "exec"
    ),
    namespace,
)
cases = [
    ("-90", "-180"),
    ("90", "180"),
    ("0", "0"),
    ("-90.0001", "0"),
    ("90.0001", "0"),
    ("0", "-180.0001"),
    ("0", "180.0001"),
    ("NaN", "0"),
    ("0", "Infinity"),
    ("-0.0", "180"),
]
lines = ["# latitude,longitude,desktop_valid"]
for lat, lon in cases:
    try:
        namespace["coordinate"](float(lat), float(lon))
        accepted = "true"
    except ValueError:
        accepted = "false"
    lines.append(f"{lat},{lon},{accepted}")
result = ("\n".join(lines) + "\n").encode()
fixture = Path(__file__).parent / "app/src/test/resources/location/desktop-coordinate.csv"
if "--write" in sys.argv:
    fixture.parent.mkdir(parents=True, exist_ok=True)
    fixture.write_bytes(result)
else:
    assert fixture.read_bytes() == result, "fixture differs from desktop coordinate guard"
print("synthetic desktop coordinate fixture verified")
