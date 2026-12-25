#!/usr/bin/env python3
"""Compare generated safe-subset phrases with the pure desktop grammar only."""

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from floodlight.core.intents import parse  # noqa: E402

ASSET = ROOT / "mobile/android/app/src/main/assets/commands-parity.txt"
CASES = (
    "status",
    "  SYSTEM   STATUS!  ",
    "health",
    "check status",
    "how are my sensors",
    "please status",
    "help",
    "help me",
    "commands",
    "what can I say",
    "list commands",
    "please help",
    "more help",
    "all commands",
    "more commands",
    "repeat",
    "say that again",
    "repeat that",
    "again",
    "repeat last message",
    "please repeat",
    "cancel",
    "cancel speech",
    "stop talking",
    "stop speaking",
    "never mind",
    "cancel that",
    "cáncel",
    "please cancel",
    "completely unrelated",
)
ALLOWED = {"status", "help", "more_help", "repeat", "cancel"}


def generate():
    rows = []
    for phrase in CASES:
        action = parse(phrase).action
        if action not in ALLOWED and action != "unknown":
            raise ValueError("fixture outside safe subset")
        rows.append(f"{phrase}|{action}\n")
    return "# generated safe-subset phrases|desktop action\n" + "".join(rows)


if __name__ == "__main__":
    text = generate()
    if "--write" in sys.argv:
        ASSET.write_text(text, encoding="utf-8")
    elif ASSET.read_text(encoding="utf-8") != text:
        raise SystemExit("Desktop command fixture mismatch")
    else:
        print("Desktop exact safe-subset command fixture matched; no models or input devices used.")
