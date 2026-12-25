# Current handoff

This branch starts from the held `version-1` snapshot. The restrictions in
AGENTS.md, ROADMAP.md and BLOCKERS.md (B-006, B-008) still apply: no full Nox or
model run, no active CI, no release, and no road or unsupervised test.

Permitted check, which replaces ONNX Runtime with an inert stub:

```sh
python tools/offline_checks/run.py
cd mobile/android && ./gradlew testDebugUnitTest assembleDebug lintDebug
```

Changed here:

- Lint, format, type and unit checks pass again, apart from the one held test
  that must execute a real model. In-process CLI tests no longer leave the
  permanent network hook installed for later tests.
- The network hook and the runtime's telemetry opt-out now come before the
  runtime import. This does not clear the privacy gate.
- Android 0.2-diagnostic: ported vision hazard rules and wording, seven practice
  earcons, typed commands, padding for system bars, an icon and backup exclusions.
  Three contract checks that Gradle never ran are now unit tests.

All 13 installed-app tests have passed on an Android 14 emulator (AOSP test
image, no hardware acceleration): 12 in one full run, and the system-bar test in
a separate run after the test itself was corrected. That image has no status bar,
so bar padding is checked with supplied sizes. Emulated sensors and audio do not
show real capture quality or audible sound. No phone has run this version.
Name the test class when running them by hand; the legacy runner otherwise scans
the whole APK first.

Next, in order: decide the runtime privacy gate (B-006), which blocks Android M3
to M6; choose a vetted local speech path (M2); then run the supervised phone
record in `mobile/android/README.md` with TalkBack. Unblocked meanwhile: terrain
and fusion rule ports with the same generated parity method.

---

# Historical handoff (Wave 3, M13)

Superseded. The commands below include held checks; do not run them.

Wave 3, M13 desktop packaging. Last verified main before this branch
[5466aca](https://github.com/Vedant-Sood/floodlights/actions/runs/50771582839).
M12 generated reports and rejected 8-bit candidates are in PERFORMANCE.md.
M13 adds the isolated wheel, frozen worker entry points, Windows build CI,
installation checks and keyboard guide. Linux Python 3.12 passed
`uv run --locked nox -s check` with 171 tests. Linux pipx and frozen CLI
replays matched the generated chair with duplicates and degraded sensing.

Next check all four jobs on the exact phase-3.2/packaging revision.
Verify the Windows artifact, recheck main and integrate only after clean
CI. Preserve unrelated branches and private data.

```sh
git status --short --branch
git log -1 --oneline
uv sync --locked --python 3.12
uv run --locked nox -s check
uv run --offline --locked floodlight models verify
uv run --offline --locked python examples/check_replay.py
```

If the core models are missing, provision them explicitly with
`uv run --locked floodlight models pull`. Do not change the verified
hashes. See PACKAGING.md for rebuilds and REVIEWS.md for earlier stages.
Open gates include physical output, target throughput, real labels,
calibration, redistribution and optional snapshots under CPU load.
See BLOCKERS.md and HUMAN_TODO.md before any supervised trial.
