"""Floodlight on-device hazard alerts."""

import os

__version__ = "0.1.0"

# Ask ONNX Runtime to stay quiet before any entry point can import it. This is an
# opt-out, not network isolation: see docs/RUNTIME_PRIVACY_STATIC_REVIEW.md.
os.environ["ORT_DISABLE_TELEMETRY"] = "1"
