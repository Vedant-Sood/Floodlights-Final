"""Run the real module entry point with generated sensors and a silent output adapter."""

import os
import subprocess
import sys

import pytest


@pytest.mark.parametrize(
    "slow,replay,broken,expected",
    [
        (True, False, False, 1),
        (False, False, False, 0),
        (True, True, False, 1),
        (False, True, False, 0),
        (False, True, True, 1),
    ],
)
def test_entry_fails_closed_without_a_fresh_result(tmp_path, slow, replay, broken, expected):
    # sitecustomize installs fixture adapters before the normal CLI imports them.
    # No model or physical sensor/output is required; Python networking is denied.
    setup = """
from floodlight.io.offline import protect_offline_process
protect_offline_process()
import time
import numpy as np
import floodlight.app as app
import floodlight.cli as cli
from floodlight.core.types import Frame

def frames(source, settings, clock, stop, replay):
    rng = np.random.default_rng(4)
    images = [rng.integers(40, 220, (64, 64, 3), dtype=np.uint8) for _ in range(2)]
    index = 0
    while not stop.is_set():
        yield Frame(clock(), images[index % 2], "generated")
        index += 1
        stop.wait(0.04)

def vision(frame):
    if SLOW:
        time.sleep(0.9)
    return [], ()

class SilentOutput:
    unavailable = False
    severity = None
    def __init__(self, *args): pass
    def start(self, notice, stamp): print(notice.text, flush=True)
    def tick(self, stamp): pass
    def stop(self): pass
    def close(self):
        if BROKEN:
            raise RuntimeError("fixture shutdown failure")

app.frames = frames
app.model_processors = lambda *args, **kwargs: app.Processors(lambda: vision, None, lambda: None)
cli.AudioOut = SilentOutput
""".replace("SLOW", str(slow)).replace("BROKEN", str(broken))
    (tmp_path / "sitecustomize.py").write_text(setup, encoding="utf-8")
    env = os.environ.copy()
    env.update(
        {
            "PYTHONPATH": str(tmp_path),
            "XDG_CACHE_HOME": str(tmp_path / "cache"),
            "XDG_CONFIG_HOME": str(tmp_path / "config"),
            "XDG_DATA_HOME": str(tmp_path / "data"),
            "FLOODLIGHT_HAZARDS__TERRAIN__ENABLED": "false",
            "FLOODLIGHT_SPEECH__ENGINE": "null",
        }
    )
    command = [sys.executable, "-m", "floodlight", "run", "--no-mic", "--max-seconds", "0.6"]
    if replay:
        fixture = tmp_path / "generated.avi"
        fixture.touch()
        command.extend(["--video", str(fixture)])
    result = subprocess.run(
        command,
        cwd=tmp_path,
        env=env,
        capture_output=True,
        text=True,
        timeout=10,
        check=False,
    )
    assert result.returncode == expected, result.stdout + result.stderr
    assert "Keep using your primary mobility aid" in result.stdout
    if slow:
        assert ("no fresh vision" if replay else "unavailable") in result.stdout.lower()
    if broken:
        assert "shutdown incomplete" in result.stdout.lower()


def test_cli_reports_missing_fresh_audio_in_a_file_replay(tmp_path, monkeypatch):
    from typer.testing import CliRunner

    import floodlight.app as pipeline_module
    import floodlight.cli as cli

    class Pipeline:
        unavailable = False
        shutdown_failed = False

        def __init__(self, *args, **kwargs):
            self.timings = self

        async def run(self, seconds):
            pass

        def summary(self):
            return {"counts": {"vision_accepted": 1}}

    video, audio = tmp_path / "generated.avi", tmp_path / "generated.wav"
    video.touch()
    audio.touch()
    monkeypatch.setattr(pipeline_module, "DesktopPipeline", Pipeline)
    monkeypatch.setattr(pipeline_module, "model_processors", lambda *args, **kwargs: None)
    monkeypatch.setattr(cli, "model_cache", lambda: tmp_path)
    monkeypatch.setattr(cli, "configure_logging", lambda: None)
    monkeypatch.setattr(cli, "AudioOut", lambda *args: None)
    result = CliRunner().invoke(cli.app, ["run", "--video", str(video), "--audio", str(audio)])
    assert result.exit_code == 1, result.output
    assert "No fresh audio results" in result.output
