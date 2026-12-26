# Blockers

- B-001 [open] Physical verification. The build environment has no PortAudio
  runtime or physical sensor access. The CLI prints announcements and tests use
  fake playback. Verify eSpeak/SAPI, critical earcon timing, and sensor recovery
  on the target devices.
- B-002 [open] Target-hardware timing. The initial 640-square YOLOX INT8 export
  frequently exhausted the freshness budget. YOLOX Nano FP32 and a smaller
  relative-depth input reduce CPU load. The overload controller slows depth
  before reducing visual processing rate or pausing terrain alerts. Validate
  the selected settings and warning lead time on the reference devices.
- B-003 [open] pypiwin32 licensing. PyPI release 223 publishes a metadata-only
  compatibility wheel that depends on pywin32. PyPI metadata and wheel
  metadata report an unknown license. See
  https://pypi.org/project/pypiwin32/223/ and THIRD_PARTY.md.
  The 223 wheel hash and contents were independently inspected in the desktop
  follow-up; neither the wheel nor PyPI supplies a license grant. The 622-byte
  hash listed in the inventory is the source archive, not the 1,674-byte wheel.

## Wave 2 open validation

Generated interactive replay reported unavailable audio output and a depth
stall. Device playback, contention, acoustic latency and screen-reader access
remain unverified. The command worker serializes optional operations, so
speech inference or a map request can delay route cues. Offline GPX and typed
commands remain available for exercises. No live provider account, serial
receiver or consented biometric evaluation was used. See HUMAN_TODO.md.

- B-004 [open] Detector recalibration. Thresholds, alert frequency and tracking
  were tuned while incorrect preprocessing suppressed real detections. Evaluate
  false alerts and recall on labeled real footage before any field use.

- B-005 [open] Optional snapshots under contention. The four-job CI matrix
  passed. The generated interactive probe completed on the hosted Ubuntu
  runner but lost its reply during overload in a two-CPU cloud workspace.
  Retesting with one vision thread also reported overload. Maintain expiry
  and suspension. Use the ordinary detector summary on constrained hosts.
  Measure under simultaneous vision, depth and sound load on target devices.

## M13 reassessment

B-001 through B-005 remain open. Local installation and generated
replays did not exercise headset or camera loss, acoustic timing,
screen readers, physical navigation, representative calibration or
accuracy. The CPU-only cloud run missed the throughput goal.
The Windows runtime and packaging dependencies require separate licensing
and signing review before wider distribution. See HUMAN_TODO.md.

- Perception evaluation execution [open]. The real snapshot probe and the
  full check were stopped by automatic review after unexpected Microsoft
  telemetry connection attempts with unknown payload. Investigate the source
  and disclosure before repeating the affected runs or equivalent branch CI.
  No model-backed paired result was produced in this workspace. See
  PAIRED_EVALUATION.md for synthetic evidence and hardware/data gates.

## Follow-up blockers

- B-006 [open] A prior perception full check was stopped by automatic approval
  review after an unattributed telemetry connection. The exact rejected command,
  initiating process and destination are not established in this checkout.
  Do not rerun it, trigger equivalent CI, or disclose data. Read-only attribution
  and independent offline tests that do not reproduce it are permitted. Source
  inspection found `ort.disable_telemetry_events()` in `models/runtime.py` and
  Python socket audit hooks in `io/offline.py`, neither of which attributes the
  prior connection or proves native-library egress is blocked. This environment
  did not permit creating a network namespace for an OS-level offline check.
  Update 2026-12-25: static review of the tagged ONNX Runtime 1.32.0 source found
  the likely cause. Importing the runtime starts a built-in Microsoft uploader
  unless `ORT_DISABLE_TELEMETRY` is set first, and the original snapshot did not
  set it. The opt-out now precedes every import in this repository.
  An owner-approved, network-blocked, import-only check of the pinned Linux
  CPython 3.12 wheel then saw no network calls with the opt-out and repeated DNS
  attempts without it. A generated identity graph then ran the same way with the
  opt-out and no network calls. See "Import check" in
  RUNTIME_PRIVACY_STATIC_REVIEW.md. The lock now holds 1.28.0, whose source has
  no such uploader. The exact 1.28.0 Linux wheel and Android AAR contain no
  telemetry endpoint strings. All three real models and the full Nox check then
  ran on Linux with networking blocked and no outside connection attempts, and
  the models also made none with the opt-out off. The owner keeps this open and
  has allowed model runs and CI. Not observed: Windows, GPU and DirectML
  runtimes, and an independent review.
- B-007 [open] The proposed Windows process-tree containment has only simulated
  API tests on Linux. It requires Windows child/grandchild, timeout, normal exit,
  nested-job, wheel and frozen executable tests. The hard-crash interval between
  suspended process creation and job assignment remains open.
- B-008 [closed 2026-12-26] Full Nox passes locally on Linux Python 3.12, and CI passed on
  the pushed head `828bb60`.
- B-009 [open] Android replay source includes an overflow guard after the
  earlier review. Random comparisons with the desktop rules and seeded damage tests of
  the map, route, picture-stream, label and vocabulary readers pass on the JVM. Android's
  own XML reader with damaged files, the voice archive reader and typed place search are
  not covered. Android keeps an alert for 1.5 s (critical) or 3 s after capture where the
  desktop keeps 0.6 to 0.75 s; which is better needs measured delays. Live sensing runs on one phone (PERFORMANCE.md). Accuracy,
  warning delivery and other phones are not established. See FINAL_INTEGRATION_REVIEW.md.

## Android follow-up

- Android native validation [open] The app bundles ONNX Runtime 1.28.0 and
  removes both network permissions from the merged manifest. Models match desktop
  on one generated picture and tone on one phone. Wider parity and other devices
  are untested.
- Android target evidence [open] Android target evidence: physical sensors, lifecycle and output
  routes, delivered warning latency, accessibility, thermal, battery and
  memory behavior need supervised budget-phone measurements. Receipt callbacks
  do not validate capture time, inference, audible delivery or hazard accuracy.
