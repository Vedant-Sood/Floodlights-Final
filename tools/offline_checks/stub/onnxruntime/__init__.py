"""Inert stand-in for ONNX Runtime: importable, but it can never run a model."""

from types import SimpleNamespace

__version__ = "0-offline-stub"
ExecutionMode = SimpleNamespace(ORT_SEQUENTIAL=0)


class SessionOptions:
    def add_session_config_entry(self, key: str, value: str) -> None:
        pass


class InferenceSession:
    def __init__(self, *args: object, **kwargs: object) -> None:
        raise RuntimeError("Model execution is held; this is an offline test stub.")


def disable_telemetry_events() -> None:
    pass


def get_available_providers() -> list[str]:
    return ["CPUExecutionProvider"]
