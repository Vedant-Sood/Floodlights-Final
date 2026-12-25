"""Deterministic software contention checks; these do not measure acoustic latency."""

import asyncio
from threading import Event, Thread

import numpy as np

from floodlight.app import DesktopPipeline, Inputs, Processors
from floodlight.config import Settings
from floodlight.core.types import Detection, Frame, Hazard, HazardKind, Severity
from floodlight.io.replay import monotonic_ms
from floodlight.io.trace import Stages
from floodlight.navigation import Navigation
from floodlight.workers.assistant import Assistant


def test_urgent_hazard_dispatch_while_snapshot_and_voice_are_blocked(monkeypatch):
    """An optional model and recognition cannot hold the hazard path or typed status."""
    settings = Settings()
    assistant = Assistant(settings, Navigation(), None, True, False, multimodal=True)
    snapshot_entered, voice_entered, release = Event(), Event(), Event()
    frame = Frame(monotonic_ms(), np.ones((8, 8, 3), np.uint8), "generated")
    assistant.observe(frame, [Detection("chair", 0.9, (0, 0, 1, 1))])
    assistant.available = True
    monkeypatch.setattr(assistant, "fresh", lambda: frame)

    def analyze(*_):
        snapshot_entered.set()
        release.wait(3)
        return "Snapshot guess only. Possibly chair."

    def capture_voice():
        voice_entered.set()
        release.wait(3)
        return "quiet mode", ""

    monkeypatch.setattr(assistant.snapshot, "_analyze", analyze)
    monkeypatch.setattr(assistant, "_capture_voice", capture_voice)
    assert "Checking" in assistant.snapshot.request(frame, {"chair"})
    assert snapshot_entered.wait(1)
    assistant.voice_cancel.clear()
    assistant.voice = Thread(target=assistant._recognize, daemon=True)
    assistant.voice.start()
    assert voice_entered.wait(1)
    status_ready = Event()
    say = assistant.say

    def record_status(text, *args, **kwargs):
        say(text, *args, **kwargs)
        if "offline" in text.lower():
            status_ready.set()

    monkeypatch.setattr(assistant, "say", record_status)
    worker = Thread(target=assistant._work, daemon=True)
    worker.start()
    assistant.commands.put("status")
    assert status_ready.wait(2)

    class Output:
        severity = None
        unavailable = False

        def __init__(self):
            self.events = []

        def start(self, notice, now):
            self.events.append((notice, now))

        def tick(self, now):
            pass

        def stop(self):
            pass

    output = Output()
    monkeypatch.setattr(assistant, "start", lambda: "")
    monkeypatch.setattr(assistant, "close", lambda: None)
    pipeline = DesktopPipeline(
        settings,
        Inputs(0, None, no_mic=True),
        Processors(lambda: None, None, lambda: None),
        output,
        monotonic_ms,
        lambda *_: iter(()),
        assistant=assistant,
    )
    now = monotonic_ms()
    hazard = Hazard(HazardKind.OBSTACLE, Severity.CRITICAL, None, None, None, 0.9, "vision", 1, now)
    pipeline._vision_results.put((Stages(now, now, now, now), [hazard]))
    try:
        asyncio.run(pipeline.run(0.3))
        assert output.events[1][0].text == "Stop. Obstacle."
        assert any("offline" in n.text.lower() for n, _ in output.events)
        assert not release.is_set()
        assert not any(n.dedupe_key.startswith("snapshot:") for n, _ in output.events)
    finally:
        release.set()
        assistant.stop.set()
        assistant.voice.join(timeout=2)
        worker.join(timeout=2)
        assistant.snapshot.close()


def test_cancel_retry_and_expiry_during_contention(monkeypatch):
    from floodlight.workers.snapshot import MAX_SNAPSHOT_MS, Snapshot

    service = Snapshot()
    entered, release = Event(), Event()
    frame = Frame(monotonic_ms(), np.ones((8, 8, 3), np.uint8), "generated")

    def analyze(*_):
        entered.set()
        release.wait(2)
        return "Snapshot guess only. Possibly chair."

    monkeypatch.setattr(service, "_analyze", analyze)
    try:
        service.request(frame, {"chair"})
        assert entered.wait(1)
        service.cancel()
        release.set()
        service._thread.join(timeout=2)
        assert service.update(False, monotonic_ms()) is None
        service.request(frame, {"chair"})
        service._thread.join(timeout=2)
        assert service.update(False, frame.t_ms + MAX_SNAPSHOT_MS) is None
        service.request(frame, {"chair"})
        service._thread.join(timeout=2)
        assert service.update(False, monotonic_ms()) is not None
    finally:
        release.set()
        service.close()
