"""Offline protections must be in place before the native runtime is imported."""

import ast
import subprocess
import sys
import tomllib
from pathlib import Path

import pytest

import floodlight

PROBE = """
import sys

import floodlight.cli as cli

events = []
cli.protect_offline_process = lambda: events.append("hook")


class Finder:
    def find_spec(self, name, path=None, target=None):
        if name == "onnxruntime":
            import os

            events.append("runtime:" + os.environ.get("ORT_DISABLE_TELEMETRY", ""))
            raise ImportError("stop before the native runtime")


sys.meta_path.insert(0, Finder())
from typer.testing import CliRunner

CliRunner().invoke(cli.app, sys.argv[1:])
print(events)
"""


@pytest.mark.parametrize("command", [["run", "--no-mic"], ["inspect-view"], ["doctor"]])
def test_hook_and_opt_out_precede_runtime_import(command):
    result = subprocess.run(
        [sys.executable, "-c", PROBE, *command], capture_output=True, text=True, timeout=25
    )
    assert result.stdout.strip() == "['hook', 'runtime:1']", result.stderr


def test_scripts_do_not_import_runtime_before_opt_out():
    """Importing ONNX Runtime starts its uploader, so floodlight must be imported first."""
    early = []
    for folder in ("examples", "scripts", "tests"):
        for path in sorted(Path(folder).rglob("*.py")):
            for node in ast.parse(path.read_text(encoding="utf-8")).body:
                if isinstance(node, ast.Import):
                    names = [alias.name for alias in node.names]
                elif isinstance(node, ast.ImportFrom):
                    names = [node.module or ""]
                else:
                    continue
                if any(name.split(".")[0] == "onnxruntime" for name in names):
                    early.append(f"{path}:{node.lineno}")
    assert early == []


def test_locked_runtime_predates_built_in_uploader():
    """ONNX Runtime 1.29 added an uploader that starts on import."""
    lock = tomllib.loads(Path("uv.lock").read_text(encoding="utf-8"))
    runtimes = {
        package["name"]: tuple(int(part) for part in package["version"].split(".")[:2])
        for package in lock["package"]
        if package["name"].startswith("onnxruntime")
    }
    assert "onnxruntime" in runtimes
    assert {name: found for name, found in runtimes.items() if found >= (1, 29)} == {}


def test_version_matches_project_metadata():
    data = tomllib.loads(Path("pyproject.toml").read_text(encoding="utf-8"))
    assert floodlight.__version__ == data["project"]["version"]
