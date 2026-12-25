"""Check paired input identity and all-or-nothing comparison reporting."""

import json
from types import SimpleNamespace

import pytest

from examples import evaluation_comparison as comparison
from floodlight.replay_eval import EvaluationError


def inputs(tmp_path, monkeypatch):
    dataset = tmp_path / "dataset"
    case = dataset / "case"
    case.mkdir(parents=True)
    for name in ("video.mp4", "audio.wav", "labels.json"):
        (case / name).write_bytes(name.encode())
    scenario = SimpleNamespace(video=case / "video.mp4", audio=case / "audio.wav")
    monkeypatch.setattr(comparison, "read_scenarios", lambda _: [scenario])
    return dataset, case


def test_pair_uses_same_video_labels_and_keeps_scores_separate(tmp_path, monkeypatch):
    dataset, case = inputs(tmp_path, monkeypatch)
    seen = []

    def run(command, **kwargs):
        assert command[1:4] == ["-m", "floodlight", "eval"]
        root = comparison.Path(command[4]) / "case"
        assert (root / "video.mp4").read_bytes() == (case / "video.mp4").read_bytes()
        assert (root / "labels.json").read_bytes() == (case / "labels.json").read_bytes()
        has_audio = (root / "audio.wav").exists()
        seen.append(has_audio)
        if has_audio:
            assert (root / "audio.wav").read_bytes() == (case / "audio.wav").read_bytes()
        run_data = {
            "no_fresh_results": ["audio"] if has_audio else [],
            "warnings": [],
            "degraded": has_audio,
        }
        metadata = {
            key: None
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
        }
        result = {**metadata, "runs": [run_data], "scores": {"matched": int(not has_audio)}}
        comparison.Path(command[command.index("--report") + 1]).write_text(json.dumps(result))
        return SimpleNamespace(returncode=0)

    monkeypatch.setattr(comparison.subprocess, "run", run)
    report = tmp_path / "report.json"
    result = comparison.compare(dataset, report, 60)
    assert seen == [False, True]
    assert result == json.loads(report.read_text())
    case_result = result["cases"][0]
    assert case_result["camera_only"]["scores"]["matched"] == 1
    assert case_result["camera_audio"]["evidence"]["no_accepted_results"] == ["audio"]
    assert case_result["camera_only"]["evidence"]["continuous_freshness_coverage"] == "not measured"


def test_failed_run_preserves_previous_report(tmp_path, monkeypatch):
    dataset, _ = inputs(tmp_path, monkeypatch)
    report = tmp_path / "report.json"
    report.write_text("previous")
    monkeypatch.setattr(
        comparison.subprocess, "run", lambda *a, **kw: SimpleNamespace(returncode=1)
    )
    with pytest.raises(EvaluationError, match="replay failed"):
        comparison.compare(dataset, report, 60)
    assert report.read_text() == "previous"


def test_pair_rejects_missing_audio_or_report_inside_input(tmp_path, monkeypatch):
    dataset, _ = inputs(tmp_path, monkeypatch)
    with pytest.raises(EvaluationError, match="outside"):
        comparison.compare(dataset, dataset / "result.json", 60)
    monkeypatch.setattr(comparison, "read_scenarios", lambda _: [SimpleNamespace(audio=None)])
    with pytest.raises(EvaluationError, match="requires synchronized"):
        comparison.compare(dataset, tmp_path / "report.json", 60)
