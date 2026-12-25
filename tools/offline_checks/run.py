"""Run lint, types, unit tests and Android parity fixtures without ONNX Runtime.

The full locked Nox and model checks are held (docs/BLOCKERS.md, B-006). This command
installs the locked dependencies except onnxruntime into its own environment, puts an
inert stub in its place and skips the one test that must execute a real model. A pass
says nothing about model output, runtime privacy or live sensors.

    python tools/offline_checks/run.py
"""

import os
import shutil
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
VENV = Path(os.environ.get("FLOODLIGHT_OFFLINE_VENV", ROOT / ".venv" / "offline-checks"))
STUB = Path(__file__).with_name("stub") / "onnxruntime"
HELD_TEST = "tests/test_model_runtime.py::test_cpu_provider_fallback_executes_tiny_model"
ANDROID = ROOT / "mobile/android"


def prepare() -> Path:
    """Create the environment and return its interpreter."""
    subprocess.run(
        ["uv", "sync", "--locked", "--python", "3.12", "--no-install-package", "onnxruntime"],
        cwd=ROOT,
        env={**os.environ, "UV_PROJECT_ENVIRONMENT": str(VENV)},
        check=True,
    )
    python = VENV / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    purelib = subprocess.run(
        [python, "-c", "import sysconfig; print(sysconfig.get_path('purelib'))"],
        capture_output=True,
        text=True,
        check=True,
    ).stdout.strip()
    target = Path(purelib) / "onnxruntime"
    if any(Path(purelib).glob("onnxruntime*.dist-info")):
        raise SystemExit("A real ONNX Runtime is installed here; refusing to continue.")
    shutil.copytree(STUB, target, dirs_exist_ok=True)
    return python


def main() -> int:
    python = prepare()
    checks = {
        "lint": ["-m", "ruff", "check", "."],
        "format": ["-m", "ruff", "format", "--check", "."],
        "types": ["-m", "mypy", "floodlight"],
    }
    # Largest files first, dealt into two groups that run side by side.
    files = [*ROOT.glob("tests/test_*.py"), *ROOT.glob("tools/*/test_*.py")]
    files.sort(key=lambda path: (-path.stat().st_size, path.name))
    for group in range(2):
        names = [str(path.relative_to(ROOT)) for path in files[group::2]]
        checks[f"tests {group + 1}/2"] = ["-m", "pytest", "-q", *names, "--deselect", HELD_TEST]
    for script in sorted([*ANDROID.glob("*fixture*.py"), *ANDROID.glob("*extract*.py")]):
        checks[script.name] = [str(script)]
    checks["check_core_artifacts.py"] = [str(ANDROID / "check_core_artifacts.py")]
    env = {**os.environ, "PYTHONPATH": str(ROOT)}

    def run(item: tuple[str, list[str]]) -> tuple[str, int, str]:
        result = subprocess.run(
            [python, *item[1]],
            cwd=ROOT,
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
        )
        return item[0], result.returncode, result.stdout

    failed = 0
    with ThreadPoolExecutor(max_workers=3) as pool:
        for name, code, output in pool.map(run, checks.items()):
            last = output.strip().splitlines()[-1:] or [""]
            print(f"{'FAIL' if code else 'ok':4} {name}: {last[0]}")
            if code:
                failed += 1
                print(output)
    print("Real model execution was not checked.")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
