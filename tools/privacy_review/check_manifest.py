"""Static candidate-manifest check; never establishes runtime privacy clearance."""

import argparse
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
NETWORK_PERMISSIONS = {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"}


def inspect(data: bytes) -> tuple[bool, str]:
    """Reject network permissions, unresolved names and unsafe XML; no app is run."""
    if len(data) > 2_000_000:
        return False, "Invalid or oversized XML"
    try:
        text = data.decode("utf-8")
        if "\x00" in text or "<!DOCTYPE" in text.upper() or "<!ENTITY" in text.upper():
            return False, "Invalid or oversized XML"
        root = ET.fromstring(text)
    except (UnicodeError, ET.ParseError):
        return False, "Invalid XML"
    if root.tag != "manifest":
        return False, "Not an Android manifest"
    permissions = []
    for item in root:
        if item.tag.startswith("uses-permission") and item.tag not in {
            "uses-permission",
            "uses-permission-sdk-23",
            "uses-permission-sdk-m",
        }:
            return False, "Unrecognized permission declaration"
        if item.tag in {"uses-permission", "uses-permission-sdk-23", "uses-permission-sdk-m"}:
            name = item.get(ANDROID + "name")
            if not name or "${" in name or name.startswith("@"):
                return False, "Unresolved permission"
            permissions.append(name)
    blocked = sorted(set(permissions) & NETWORK_PERMISSIONS)
    if blocked:
        return False, "Network permission present: " + ", ".join(blocked)
    return True, "No listed network permissions. Static XML only; privacy NOT cleared."


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "manifest", type=Path, help="Text manifest; provenance must be checked separately"
    )
    args = parser.parse_args()
    try:
        if args.manifest.stat().st_size > 2_000_000:
            raise ValueError("oversized")
        result, message = inspect(args.manifest.read_bytes())
    except (OSError, ValueError):
        result, message = False, "Cannot read manifest"
    print(message, file=sys.stdout if result else sys.stderr)
    return 0 if result else 1


if __name__ == "__main__":
    raise SystemExit(main())
