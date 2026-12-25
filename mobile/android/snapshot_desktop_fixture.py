#!/usr/bin/env python3
"""Check generated nouns against only the desktop pure allowlist and noun function AST."""

import ast
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[2]
source = root / "floodlight/models/adapters/vlm.py"
tree = ast.parse(source.read_text())
assignment = next(
    x
    for x in tree.body
    if isinstance(x, ast.Assign)
    and any(isinstance(t, ast.Name) and t.id == "OBJECTS" for t in x.targets)
)
objects = ast.literal_eval(assignment.value.args[0])
function = next(x for x in tree.body if isinstance(x, ast.FunctionDef) and x.name == "noun")
function.returns = None
for argument in function.args.args:
    argument.annotation = None
scope = {"OBJECTS": objects}
exec(
    compile(
        ast.fix_missing_locations(ast.Module(body=[function], type_ignores=[])), str(source), "exec"
    ),
    scope,
)
cases = [
    *sorted(objects),
    "The Chair.",
    "a box",
    "AN APPLE",
    "go left",
    "traffic light",
    "chair then move",
    "chair..",
    "person",
    "tree.",
]
text = "".join(f"{value}\t{scope['noun'](value) or '-'}\n" for value in cases)
fixture = Path(__file__).parent / "app/src/test/resources/optionaltext/desktop-nouns.tsv"
if "--write" in sys.argv:
    fixture.parent.mkdir(parents=True, exist_ok=True)
    fixture.write_text(text)
else:
    assert fixture.read_text() == text, "fixture differs from desktop noun policy"
print(f"{len(cases)} generated desktop noun fixtures verified")
