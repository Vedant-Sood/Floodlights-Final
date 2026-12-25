# Current handoff

Experimental. No road or unsupervised test, release or accuracy claim is permitted.
AGENTS.md lists what the owner allows.

```sh
uv run --locked nox -s check
python tools/offline_checks/run.py                       # same, with no model runtime
cd mobile/android && ./gradlew testDebugUnitTest assembleDebug lintDebug
```

Changed here:

- ONNX Runtime is pinned to 1.28.0 on desktop and Android, a version without the
  built-in uploader. The opt-out is still set before every desktop import.
- Android 0.3 adds an opt-in live section: YOLOX objects, relative depth and YAMNet
  sounds run on the phone, pass through the ported hazard rules and arbiter, and can
  play an alert tone and a sentence from an on-device system voice.
- Android has Assist, Tools, Route and Settings pages. The old diagnostics open from
  Settings. The first start offers pace setup.
- Pace setup counts ten steps and takes the measured distance. Alerts then add phrases
  such as "about 4 paces". Real accuracy has not been measured.
- Spoken commands work on every page through a wide button, a held volume-up button or a
  headset button. Generated sound files were recognized, but
  real use is unreliable: the first microphone try failed and Indian accents are not
  understood. Improving this is planned later work. Every action still has a button.
- Find and Describe can name the kind of room. Doors cannot be found.
- Tools read printed text, describe what is recognized, help find an object, and name a
  color or the light level.
- Route plans on an OpenStreetMap file or follows a GPX file, draws the route, and says
  when the walker leaves it, returns or turns back. It has not been walked.
- `VideoSource` is the place to add a clip-on camera. A generated source is tested; no
  real external camera has been connected.
- More household objects are named, and a floor rule flags unnamed objects standing on
  the floor. An owner's indoor test found chairs and people and missed a table and a
  stool; the fix has not been retested with real furniture.
- Five practice earcons have new, more distinct patterns on desktop and Android.
- CI is active again for this repository.

Model files are not in Git. To build live AI, copy the three registry files to
`mobile/android/live-models/models/{detector,depth,audio}.onnx`. Their digests are
checked at load. A build without them reports Assist as not available. Reading needs
`text-find.onnx` and `text-read.onnx` in the same folder, spoken commands need three
`voice-` files and rooms need `rooms.onnx`; see MODELS.md.

The installed-app tests pass on one Android 15 phone, with and without model files;
the speed and endurance tests skip themselves when models or the request are missing.
Version 0.2 also passed on an Android 14 emulator without a status bar, so bar padding
is checked with supplied sizes. Name the test class when running tests by hand; the
legacy runner otherwise scans the whole APK first.

Measured results are in PERFORMANCE.md. Open: hazard accuracy, false and missed
alerts, real voices, room names in real homes, pace distances, reading real signs, acoustic latency, TalkBack, camera and microphone blocking from Quick
Settings, a person's view of the new sounds, and any use while walking.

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
