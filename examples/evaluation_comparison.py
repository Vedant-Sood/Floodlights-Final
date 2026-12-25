"""Paired offline replay comparison; does not measure delivered output or field accuracy."""

import argparse
import hashlib
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any

from floodlight.exercise import _sha256, write_report
from floodlight.replay_eval import EvaluationError, read_scenarios


def compare(
    dataset: Path, report: Path, max_seconds: float, config: Path | None = None
) -> dict[str, Any]:
    """Run each case through the real CLI with and without its synchronized audio.

    Input media are copied to private temporary roots, with byte identity checked
    before both runs. Existing reports are replaced only after every run succeeds.
    """
    if report.resolve().is_relative_to(dataset.resolve()):
        raise EvaluationError("Save the report outside the input directory.")
    scenarios = read_scenarios(dataset)
    if any(s.audio is None for s in scenarios):
        raise EvaluationError("Every paired scenario requires synchronized audio.wav.")
    rows: list[dict[str, Any]] = []
    with tempfile.TemporaryDirectory(prefix="floodlight-comparison-") as temp:
        root = Path(temp)
        for index, scenario in enumerate(scenarios):
            labels = scenario.video.parent / "labels.json"
            originals = {
                "video.mp4": scenario.video,
                "labels.json": labels,
                "audio.wav": scenario.audio,
            }
            hashes = {name: _sha256(path) for name, path in originals.items() if path is not None}
            pair: dict[str, Any] = {}
            for mode in ("camera_only", "camera_audio"):
                target = root / f"{index}-{mode}" / "case"
                target.mkdir(parents=True)
                for name in (
                    "video.mp4",
                    "labels.json",
                    *(["audio.wav"] if mode == "camera_audio" else []),
                ):
                    source = originals[name]
                    assert source is not None
                    shutil.copyfile(source, target / name)
                    if _sha256(target / name) != hashes[name] or _sha256(source) != hashes[name]:
                        raise EvaluationError(
                            "Input changed while preparing the paired comparison."
                        )
                output = root / f"{index}-{mode}.json"
                command = [
                    sys.executable,
                    "-m",
                    "floodlight",
                    "eval",
                    str(target.parent),
                    "--max-seconds",
                    str(max_seconds),
                    "--report",
                    str(output),
                ]
                if config is not None:
                    command.extend(["--config", str(config)])
                try:
                    completed = subprocess.run(
                        command,
                        capture_output=True,
                        text=True,
                        check=False,
                        timeout=max_seconds + 45,
                    )
                except subprocess.TimeoutExpired as error:
                    raise EvaluationError(
                        f"{mode} replay timed out. No comparison published."
                    ) from error
                if completed.returncode != 0 or not output.is_file():
                    raise EvaluationError(f"{mode} replay failed. No comparison published.")
                result = json.loads(output.read_text(encoding="utf-8"))
                run = result["runs"][0]
                pair[mode] = {
                    "scores": result["scores"],
                    "run": run,
                    "metadata": {
                        key: result[key]
                        for key in (
                            "git",
                            "config_sha256",
                            "os",
                            "machine",
                            "python",
                            "onnxruntime",
                            "requested_providers",
                            "available_providers",
                            "models",
                            "process_cpu_ms",
                        )
                    },
                    "evidence": {
                        "no_accepted_results": run["no_fresh_results"],
                        "health_warnings": run["warnings"],
                        "degraded": run["degraded"],
                        "continuous_freshness_coverage": "not measured",
                    },
                }
            # Detect mutation after the first run too, including the audio file.
            if any(
                path is None or _sha256(path) != hashes[name] for name, path in originals.items()
            ):
                raise EvaluationError("Input changed during paired replay.")
            rows.append(
                {
                    "case_sha256": hashlib.sha256(
                        (hashes["video.mp4"] + hashes["labels.json"]).encode()
                    ).hexdigest(),
                    "audio_sha256": hashes["audio.wav"],
                    "camera_only": pair["camera_only"],
                    "camera_audio": pair["camera_audio"],
                }
            )
    result = {
        "schema": "floodlight-paired-evaluation-v1",
        "measurement": "software dispatch through offline CLI; no acoustic playback or contention",
        "limitations": [
            "Generated inputs are regression fixtures, not field recall or optical certainty.",
            "Software timing is not acoustic onset latency.",
            "No accepted results or health warnings indicate degraded evidence; "
            "their absence does not establish continuous freshness coverage.",
            "Input identity is checked; held-out independence, consent, licensing "
            "and labels require independent review.",
            "Camera-only is run first; shared-host load and startup affect individual timings.",
        ],
        "case_count": len(rows),
        "cases": rows,
    }
    write_report(report, result)
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "dataset", type=Path, help="private scenario root with audio for every case"
    )
    parser.add_argument("--report", required=True, type=Path, help="private output outside dataset")
    parser.add_argument("--max-seconds", type=float, default=60, help="per-run time budget")
    parser.add_argument("--config", type=Path)
    args = parser.parse_args()
    if not 1 <= args.max_seconds <= 3600:
        parser.error("--max-seconds must be between 1 and 3600")
    try:
        result = compare(args.dataset, args.report, args.max_seconds, args.config)
    except (EvaluationError, OSError, ValueError, KeyError, IndexError) as error:
        print(f"Comparison incomplete: {error}", file=sys.stderr)
        return 1
    print(f"Compared {result['case_count']} paired cases at software dispatch.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
