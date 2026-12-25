"""Shared test isolation."""

import pytest


@pytest.fixture(autouse=True)
def no_permanent_audit_hook(monkeypatch):
    """In-process CLI calls must not install an audit hook, which Python cannot remove.

    Tests of the hook itself run it in a subprocess, which this does not affect.
    """
    monkeypatch.setattr("floodlight.io.offline.protect_offline_process", lambda: None)
    monkeypatch.setattr("floodlight.cli.protect_offline_process", lambda: None)
